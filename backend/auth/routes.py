
import re
import uuid
import hashlib
import hmac
import os
import secrets
import json
from collections.abc import Mapping
from datetime import timedelta
from enum import Enum

from flask import Blueprint, request, jsonify, current_app
from fido2.server import Fido2Server, reject_cross_origin
from fido2.utils import websafe_encode
from fido2.webauthn import (
    AttestedCredentialData,
    PublicKeyCredentialRpEntity,
    PublicKeyCredentialUserEntity,
    ResidentKeyRequirement,
    UserVerificationRequirement
)
from flask_jwt_extended import (
    create_access_token,
    decode_token,
    jwt_required,
    get_jwt_identity,
    get_jwt
)
from cryptography.fernet import Fernet, InvalidToken
import pyotp
from sqlalchemy.exc import IntegrityError
from werkzeug.security import check_password_hash, generate_password_hash

from backend.extensions import db
from backend.auth.models import (
    AccountSecurity,
    AuthChallenge,
    AuthSession,
    ContactChangeRequest,
    PasskeyChallenge,
    PendingRegistration,
    RecoveryCode,
    PasswordHistory,
    PasskeyCredential,
    SecurityEvent,
    TotpReplay,
    TokenBlocklist,
    User,
    utc_expired,
    utc_now
)
from backend.auth.otp import OtpError, issue_otp, verify_otp
from backend.auth.providers import DeliveryError, send_security_notification
from backend.auth.rate_limit import limiter, initialize_rate_limiter_for_blueprint


auth_bp = Blueprint("auth", __name__, url_prefix="/api/auth")
auth_bp.record_once(initialize_rate_limiter_for_blueprint)


@auth_bp.errorhandler(429)
def handle_rate_limit(_error):
    return jsonify({
        "success": False,
        "message": "Too many requests. Please wait and try again."
    }), 429


# ==========================================
# 1. USER REGISTRATION
# ==========================================

@auth_bp.route("/register", methods=["POST"])
@limiter.limit("5 per minute")
def register():
    data = request.get_json(silent=True)

    if not isinstance(data, dict):
        return jsonify({
            "success": False,
            "message": "Valid JSON data is required."
        }), 400

    name = data.get("name")
    email = data.get("email")
    phone = data.get("phone_number")
    password = data.get("password", "")

    if (
        not isinstance(name, str)
        or not isinstance(email, str)
        or not isinstance(phone, str)
    ):
        return jsonify({
            "success": False, "message": "Invalid name, email, or phone number."
        }), 400

    if not isinstance(password, str):
        return jsonify({
            "success": False,
            "message": "Invalid password."
        }), 400

    name = name.strip()
    email = email.strip().lower()
    phone = phone.strip()

    if not name or not email or not phone or not password:
        return jsonify({
            "success": False,
            "message": "All fields are required."
        }), 400

    if len(name) > 100:
        return jsonify({
            "success": False,
            "message": "Name is too long."
        }), 400

    if len(email) > 255 or not re.fullmatch(
        r"[^@\s]+@[^@\s]+\.[^@\s]+",
        email
    ):
        return jsonify({
            "success": False,
            "message": "Enter a valid email address."
        }), 400

    if not _valid_password(password):
        return jsonify({
            "success": False,
            "message": "Use 12 to 128 characters including uppercase, lowercase, a number, and a symbol."
        }), 400

    if (
        not re.fullmatch(r"\+[1-9]\d{7,14}", phone)
        or len(name) > 100
    ):
        return jsonify({
            "success": False,
            "message": "Enter a valid name and phone number in E.164 format."
        }), 400

    existing_user = User.query.filter_by(email=email).first()
    existing_phone = AccountSecurity.query.filter_by(phone_e164=phone).first()
    pending = PendingRegistration.query.filter(
        (PendingRegistration.email == email)
        | (PendingRegistration.phone_e164 == phone)
    ).first()
    contact_reservations = ContactChangeRequest.query.filter(
        (
            (ContactChangeRequest.contact_type == "email")
            & (ContactChangeRequest.target == email)
        )
        | (
            (ContactChangeRequest.contact_type == "phone")
            & (ContactChangeRequest.target == phone)
        )
    ).all()
    active_reservation = False
    for reservation in contact_reservations:
        if utc_expired(reservation.expires_at):
            db.session.delete(reservation)
        else:
            active_reservation = True
    if pending is not None and utc_expired(pending.expires_at):
        AuthChallenge.query.filter_by(pending_registration_id=pending.id).delete()
        db.session.delete(pending)
        db.session.commit()
        pending = None

    if (
        existing_user is not None
        or existing_phone is not None
        or pending is not None
        or active_reservation
    ):
        return jsonify({
            "success": False,
            "message": "Email or phone number is already registered."
        }), 409

    registration_id = str(uuid.uuid4())
    pending_registration = PendingRegistration(
        id=registration_id,
        name=name,
        email=email,
        phone_e164=phone,
        password_hash=generate_password_hash(password),
        created_at=utc_now(),
        expires_at=utc_now() + timedelta(hours=24)
    )
    db.session.add(pending_registration)
    try:
        db.session.commit()
    except IntegrityError:
        db.session.rollback()
        return jsonify({
            "success": False,
            "message": "Email or phone number is already registered."
        }), 409

    try:
        issue_otp(
            "registration_email", "email", email,
            pending_registration_id=registration_id
        )
        issue_otp(
            "registration_phone", "sms", phone,
            pending_registration_id=registration_id
        )
    except DeliveryError:
        current_app.logger.warning("Registration verification delivery failed.")
        return jsonify({
            "success": False,
            "message": "Could not deliver verification codes. Retry after the resend cooldown.",
            "registration_id": registration_id
        }), 503
    except OtpError as error:
        return jsonify({"success": False, "message": str(error)}), error.status_code

    return jsonify({
        "success": True,
        "message": "Verification codes sent.",
        "registration_id": registration_id,
        "expires_in": 300,
        "resend_after": 60
    }), 202


@auth_bp.route("/register/verify", methods=["POST"])
@limiter.limit("10 per minute")
def verify_registration():
    data = request.get_json(silent=True)
    if not isinstance(data, dict):
        return jsonify({"success": False, "message": "Valid JSON data is required."}), 400

    registration_id = data.get("registration_id")
    channel = data.get("channel")
    code = data.get("code")
    if (
        not isinstance(registration_id, str)
        or channel not in ("email", "sms")
        or not isinstance(code, str)
        or not re.fullmatch(r"\d{6}", code)
    ):
        return jsonify({"success": False, "message": "Invalid verification request."}), 400

    pending = db.session.get(PendingRegistration, registration_id)
    if pending is None:
        return jsonify({"success": False, "message": "Registration request was not found."}), 404
    if utc_expired(pending.expires_at):
        AuthChallenge.query.filter_by(pending_registration_id=registration_id).delete()
        db.session.delete(pending)
        db.session.commit()
        return jsonify({"success": False, "message": "Registration request has expired."}), 410

    verified_attribute = "email_verified" if channel == "email" else "phone_verified"
    if not getattr(pending, verified_attribute):
        purpose = "registration_email" if channel == "email" else "registration_phone"
        challenge = AuthChallenge.query.filter_by(
            pending_registration_id=registration_id,
            purpose=purpose,
            channel=channel,
            consumed_at=None
        ).order_by(AuthChallenge.created_at.desc()).first()
        if challenge is None:
            return jsonify({"success": False, "message": "No active verification code."}), 410
        try:
            verify_otp(challenge, code)
        except OtpError as error:
            return jsonify({"success": False, "message": str(error)}), error.status_code
        setattr(pending, verified_attribute, True)
        db.session.commit()

    if pending.email_verified and pending.phone_verified:
        user = User(name=pending.name, email=pending.email, password_hash=pending.password_hash)
        db.session.add(user)
        try:
            db.session.flush()
            db.session.add(AccountSecurity(
                user_id=user.id,
                phone_e164=pending.phone_e164,
                email_verified=True,
                phone_verified=True
            ))
            db.session.add(PasswordHistory(
                user_id=user.id,
                password_hash=pending.password_hash
            ))
            db.session.add(SecurityEvent(
                user_id=user.id,
                event_type="registration_completed",
                details="Email and phone verified"
            ))
            AuthChallenge.query.filter_by(
                pending_registration_id=registration_id
            ).delete()
            db.session.delete(pending)
            db.session.commit()
        except IntegrityError:
            db.session.rollback()
            return jsonify({
                "success": False,
                "message": "Email or phone number is already registered."
            }), 409
        return jsonify({
            "success": True,
            "message": "Registration successful. You can now sign in.",
            "email_verified": True,
            "phone_verified": True,
            "registered": True
        }), 201

    return jsonify({
        "success": True,
        "message": "Verification accepted.",
        "email_verified": pending.email_verified,
        "phone_verified": pending.phone_verified,
        "registered": False
    }), 200


@auth_bp.route("/register/resend", methods=["POST"])
@limiter.limit("5 per minute")
def resend_registration_otp():
    data = request.get_json(silent=True)
    registration_id = data.get("registration_id") if isinstance(data, dict) else None
    channel = data.get("channel") if isinstance(data, dict) else None
    if not isinstance(registration_id, str) or channel not in ("email", "sms"):
        return jsonify({"success": False, "message": "Invalid resend request."}), 400

    pending = db.session.get(PendingRegistration, registration_id)
    if pending is None or utc_expired(pending.expires_at):
        return jsonify({"success": False, "message": "Registration request was not found or expired."}), 404
    if (channel == "email" and pending.email_verified) or (
        channel == "sms" and pending.phone_verified
    ):
        return jsonify({"success": False, "message": "This contact is already verified."}), 409

    try:
        if channel == "email":
            issue_otp(
                "registration_email", "email", pending.email,
                pending_registration_id=registration_id
            )
        else:
            issue_otp(
                "registration_phone", "sms", pending.phone_e164,
                pending_registration_id=registration_id
            )
    except OtpError as error:
        return jsonify({"success": False, "message": str(error)}), error.status_code
    except DeliveryError:
        current_app.logger.warning("Registration verification resend failed.")
        return jsonify({"success": False, "message": "Verification delivery failed."}), 503

    return jsonify({
        "success": True,
        "message": "Verification code sent.",
        "expires_in": 300,
        "resend_after": 60
    }), 200


@auth_bp.route("/account/verify-contact/start", methods=["POST"])
@limiter.limit("5 per minute")
def start_legacy_contact_verification():
    data = request.get_json(silent=True)
    if not isinstance(data, dict):
        return jsonify({"success": False, "message": "Valid JSON data is required."}), 400
    email = data.get("email")
    password = data.get("password")
    phone = data.get("phone_number")
    if not all(isinstance(value, str) and value for value in (email, password, phone)):
        return jsonify({"success": False, "message": "Email, password, and phone number are required."}), 400

    email = email.strip().lower()
    phone = phone.strip()
    user = User.query.filter_by(email=email).first()
    if user is None or not user.check_password(password):
        return jsonify({"success": False, "message": "Invalid email or password."}), 401
    if not re.fullmatch(r"\+[1-9]\d{7,14}", phone):
        return jsonify({"success": False, "message": "Enter a valid phone number in E.164 format."}), 400

    existing_phone = AccountSecurity.query.filter(
        AccountSecurity.phone_e164 == phone,
        AccountSecurity.user_id != user.id
    ).first()
    if existing_phone:
        return jsonify({"success": False, "message": "Phone number is already registered."}), 409

    profile = db.session.get(AccountSecurity, user.id)
    if profile and profile.email_verified and profile.phone_verified:
        return jsonify({"success": False, "message": "Account contacts are already verified."}), 409
    if profile is None:
        profile = AccountSecurity(
            user_id=user.id,
            phone_e164=phone,
            email_verified=False,
            phone_verified=False
        )
        db.session.add(profile)
    elif not profile.phone_verified:
        profile.phone_e164 = phone
    db.session.commit()

    try:
        if not profile.email_verified:
            issue_otp("legacy_email", "email", user.email, user_id=user.id)
        if not profile.phone_verified:
            issue_otp("legacy_phone", "sms", profile.phone_e164, user_id=user.id)
    except OtpError as error:
        return jsonify({"success": False, "message": str(error)}), error.status_code
    except DeliveryError:
        current_app.logger.warning("Legacy contact verification delivery failed.")
        return jsonify({"success": False, "message": "Verification delivery failed."}), 503

    return jsonify({
        "success": True,
        "message": "Verification codes sent.",
        "email_verified": profile.email_verified,
        "phone_verified": profile.phone_verified,
        "expires_in": 300,
        "resend_after": 60
    }), 202


@auth_bp.route("/account/verify-contact", methods=["POST"])
@limiter.limit("10 per minute")
def verify_legacy_contact():
    data = request.get_json(silent=True)
    if not isinstance(data, dict):
        return jsonify({"success": False, "message": "Valid JSON data is required."}), 400
    email = data.get("email")
    password = data.get("password")
    channel = data.get("channel")
    code = data.get("code")
    if (
        not isinstance(email, str)
        or not isinstance(password, str)
        or channel not in ("email", "sms")
        or not isinstance(code, str)
        or not re.fullmatch(r"\d{6}", code)
    ):
        return jsonify({"success": False, "message": "Invalid contact verification request."}), 400
    user = User.query.filter_by(email=email.strip().lower()).first()
    if user is None or not user.check_password(password):
        return jsonify({"success": False, "message": "Invalid email or password."}), 401
    profile = db.session.get(AccountSecurity, user.id)
    if profile is None:
        return jsonify({"success": False, "message": "Start contact verification first."}), 409

    verified_attribute = "email_verified" if channel == "email" else "phone_verified"
    if not getattr(profile, verified_attribute):
        purpose = "legacy_email" if channel == "email" else "legacy_phone"
        challenge = AuthChallenge.query.filter_by(
            user_id=user.id,
            purpose=purpose,
            channel=channel,
            consumed_at=None
        ).order_by(AuthChallenge.created_at.desc()).first()
        if challenge is None:
            return jsonify({"success": False, "message": "No active verification code."}), 410
        try:
            verify_otp(challenge, code)
        except OtpError as error:
            return jsonify({"success": False, "message": str(error)}), error.status_code
        setattr(profile, verified_attribute, True)
        db.session.commit()

    contacts_verified = profile.email_verified and profile.phone_verified
    if contacts_verified:
        _record_security_event("legacy_contacts_verified", user.id)
        db.session.commit()
    return jsonify({
        "success": True,
        "message": "Contacts verified." if contacts_verified else "Verification accepted.",
        "email_verified": profile.email_verified,
        "phone_verified": profile.phone_verified,
        "account_ready": contacts_verified
    }), 200


@auth_bp.route("/account/contact-change", methods=["POST"])
@limiter.limit("5 per hour")
@jwt_required()
def start_contact_change():
    user_id = int(get_jwt_identity())
    user = db.session.get(User, user_id)
    profile = db.session.get(AccountSecurity, user_id)
    data = request.get_json(silent=True)
    if user is None or profile is None:
        return jsonify({"success": False, "message": "Account security profile was not found."}), 404
    if not isinstance(data, dict):
        return jsonify({"success": False, "message": "Valid JSON data is required."}), 400

    contact_type = data.get("contact_type")
    target = data.get("new_value")
    password = data.get("password")
    totp_code = data.get("totp_code")
    if contact_type not in ("email", "phone") or not isinstance(target, str):
        return jsonify({"success": False, "message": "Invalid contact change request."}), 400
    target = target.strip()
    if contact_type == "email":
        target = target.lower()
        if len(target) > 255 or not re.fullmatch(r"[^@\s]+@[^@\s]+\.[^@\s]+", target):
            return jsonify({"success": False, "message": "Enter a valid email address."}), 400
        if target == user.email:
            return jsonify({"success": False, "message": "This email address is already on the account."}), 409
        channel = "email"
        used_contact = User.query.filter_by(email=target).first()
        pending_contact = PendingRegistration.query.filter_by(email=target).first()
    else:
        if not re.fullmatch(r"\+[1-9]\d{7,14}", target):
            return jsonify({"success": False, "message": "Enter a valid phone number in E.164 format."}), 400
        if target == profile.phone_e164:
            return jsonify({"success": False, "message": "This phone number is already on the account."}), 409
        channel = "sms"
        used_contact = AccountSecurity.query.filter(
            AccountSecurity.phone_e164 == target,
            AccountSecurity.user_id != user_id
        ).first()
        pending_contact = PendingRegistration.query.filter_by(phone_e164=target).first()
    reservations = ContactChangeRequest.query.filter_by(
        contact_type=contact_type,
        target=target
    ).all()
    reserved_by_another_user = False
    for reservation in reservations:
        if utc_expired(reservation.expires_at):
            db.session.delete(reservation)
        elif reservation.user_id != user_id:
            reserved_by_another_user = True
    if used_contact is not None or pending_contact is not None or reserved_by_another_user:
        return jsonify({"success": False, "message": "Email or phone number is already registered."}), 409
    if not isinstance(password, str) or not user.check_password(password):
        return jsonify({"success": False, "message": "Current password is incorrect."}), 401

    if profile.totp_enabled:
        if not isinstance(totp_code, str) or not re.fullmatch(r"\d{6}", totp_code):
            return jsonify({"success": False, "message": "Authenticator verification is required."}), 401
        try:
            secret = _totp_fernet().decrypt(profile.totp_secret_encrypted).decode("ascii")
        except (InvalidToken, UnicodeDecodeError, TypeError) as error:
            raise RuntimeError("Stored authenticator data could not be decrypted.") from error
        if not _consume_totp_code(user_id, secret, totp_code):
            return jsonify({"success": False, "message": "Authenticator code is incorrect."}), 401

    ContactChangeRequest.query.filter_by(user_id=user_id).delete(synchronize_session=False)
    for challenge in AuthChallenge.query.filter_by(
        user_id=user_id,
        purpose="contact_change",
        consumed_at=None
    ).all():
        challenge.consumed_at = utc_now()
    db.session.commit()

    try:
        challenge = issue_otp(
            "contact_change",
            channel,
            target,
            user_id=user_id
        )
    except OtpError as error:
        return jsonify({"success": False, "message": str(error)}), error.status_code
    except DeliveryError:
        current_app.logger.warning("Contact change verification delivery failed.")
        return jsonify({"success": False, "message": "Verification delivery failed."}), 503

    change = ContactChangeRequest(
        id=str(uuid.uuid4()),
        user_id=user_id,
        contact_type=contact_type,
        target=target,
        challenge_id=challenge.id,
        created_at=utc_now(),
        expires_at=challenge.expires_at
    )
    db.session.add(change)
    try:
        db.session.commit()
    except IntegrityError:
        db.session.rollback()
        stored_challenge = db.session.get(AuthChallenge, challenge.id)
        if stored_challenge is not None:
            stored_challenge.consumed_at = utc_now()
            db.session.commit()
        return jsonify({"success": False, "message": "Email or phone number is already registered."}), 409
    return jsonify({
        "success": True,
        "message": "Verification code sent.",
        "contact_change_id": change.id,
        "channel": channel,
        "expires_in": 300,
        "resend_after": 60
    }), 202


@auth_bp.route("/account/contact-change/resend", methods=["POST"])
@limiter.limit("5 per hour")
@jwt_required()
def resend_contact_change():
    user_id = int(get_jwt_identity())
    data = request.get_json(silent=True)
    change_id = data.get("contact_change_id") if isinstance(data, dict) else None
    if not isinstance(change_id, str):
        return jsonify({"success": False, "message": "Invalid contact change request."}), 400
    change = db.session.get(ContactChangeRequest, change_id)
    if change is None or change.user_id != user_id:
        return jsonify({"success": False, "message": "Contact change request was not found."}), 404
    channel = "email" if change.contact_type == "email" else "sms"
    try:
        challenge = issue_otp(
            "contact_change",
            channel,
            change.target,
            user_id=user_id
        )
    except OtpError as error:
        return jsonify({"success": False, "message": str(error)}), error.status_code
    except DeliveryError:
        current_app.logger.warning("Contact change verification resend failed.")
        return jsonify({"success": False, "message": "Verification delivery failed."}), 503
    change.challenge_id = challenge.id
    change.expires_at = challenge.expires_at
    db.session.commit()
    return jsonify({
        "success": True,
        "message": "Verification code sent.",
        "expires_in": 300,
        "resend_after": 60
    }), 200


@auth_bp.route("/account/contact-change/verify", methods=["POST"])
@limiter.limit("10 per minute")
@jwt_required()
def verify_contact_change():
    user_id = int(get_jwt_identity())
    data = request.get_json(silent=True)
    change_id = data.get("contact_change_id") if isinstance(data, dict) else None
    code = data.get("code") if isinstance(data, dict) else None
    if not isinstance(change_id, str) or not isinstance(code, str) or not re.fullmatch(r"\d{6}", code):
        return jsonify({"success": False, "message": "Invalid contact verification request."}), 400
    change = db.session.get(ContactChangeRequest, change_id)
    if change is None or change.user_id != user_id:
        return jsonify({"success": False, "message": "Contact change request was not found."}), 404
    challenge = db.session.get(AuthChallenge, change.challenge_id)
    if challenge is None or challenge.user_id != user_id or challenge.purpose != "contact_change":
        return jsonify({"success": False, "message": "Contact change verification was not found."}), 410
    if change.contact_type == "email":
        duplicate = User.query.filter(
            User.email == change.target,
            User.id != user_id
        ).first()
    else:
        duplicate = AccountSecurity.query.filter(
            AccountSecurity.phone_e164 == change.target,
            AccountSecurity.user_id != user_id
        ).first()
    if duplicate is not None:
        db.session.delete(change)
        challenge.consumed_at = utc_now()
        db.session.commit()
        return jsonify({"success": False, "message": "Email or phone number is already registered."}), 409
    try:
        verify_otp(challenge, code)
    except OtpError as error:
        return jsonify({"success": False, "message": str(error)}), error.status_code

    profile = db.session.get(AccountSecurity, user_id)
    user = db.session.get(User, user_id)
    if profile is None or user is None:
        return jsonify({"success": False, "message": "Account security profile was not found."}), 404
    contact_type = change.contact_type
    previous_email = user.email if profile.email_verified else None
    previous_phone = profile.phone_e164 if profile.phone_verified else None
    if contact_type == "email":
        user.email = change.target
        profile.email_verified = True
        event_detail = "Email address changed"
        notification = "Your CyberSOS email address was changed."
    else:
        profile.phone_e164 = change.target
        profile.phone_verified = True
        event_detail = "Phone number changed"
        notification = "Your CyberSOS phone number was changed."
    _record_security_event("contact_changed", user_id, event_detail)
    db.session.delete(change)
    try:
        db.session.commit()
    except IntegrityError:
        db.session.rollback()
        stale_change = db.session.get(ContactChangeRequest, change_id)
        if stale_change is not None:
            db.session.delete(stale_change)
            db.session.commit()
        return jsonify({"success": False, "message": "Email or phone number is already registered."}), 409

    notice = f"{notification} If this wasn't you, secure your account."
    _deliver_security_notification("email", previous_email, notice)
    _deliver_security_notification("sms", previous_phone, notice)
    return jsonify({
        "success": True,
        "message": "Contact updated and verified.",
        "contact_type": contact_type,
        "email_verified": profile.email_verified,
        "phone_verified": profile.phone_verified
    }), 200


# ==========================================
# 2. USER LOGIN
# ==========================================

def _address_hash():
    address = request.remote_addr or ""
    key = str(current_app.config["JWT_SECRET_KEY"]).encode("utf-8")
    return hmac.new(key, address.encode("utf-8"), hashlib.sha256).hexdigest()


def _record_security_event(event_type, user_id=None, details=None):
    db.session.add(SecurityEvent(
        user_id=user_id,
        event_type=event_type,
        remote_address_hash=_address_hash(),
        details=details
    ))


def _deliver_security_notification(channel, recipient, message):
    if not recipient:
        return
    try:
        send_security_notification(channel, recipient, message)
    except DeliveryError:
        current_app.logger.warning("Security notification delivery failed.")


def _notify_verified_contacts(user_id, message):
    user = db.session.get(User, user_id)
    profile = db.session.get(AccountSecurity, user_id)
    if user is None or profile is None:
        return
    if profile.email_verified:
        _deliver_security_notification("email", user.email, message)
    if profile.phone_verified:
        _deliver_security_notification("sms", profile.phone_e164, message)


def _totp_fernet():
    key = os.environ.get("CYBERSOS_TOTP_ENCRYPTION_KEY")
    if not key:
        raise RuntimeError("CYBERSOS_TOTP_ENCRYPTION_KEY is not configured.")
    try:
        return Fernet(key.encode("ascii"))
    except (ValueError, UnicodeEncodeError) as error:
        raise RuntimeError("CYBERSOS_TOTP_ENCRYPTION_KEY must be a Fernet key.") from error


def _create_totp_challenge(user_id):
    now = utc_now()
    challenge = AuthChallenge(
        id=str(uuid.uuid4()),
        purpose="login_mfa",
        channel="totp",
        user_id=user_id,
        created_at=now,
        expires_at=now + timedelta(minutes=5),
        resend_after=now + timedelta(seconds=60)
    )
    AuthChallenge.query.filter_by(
        user_id=user_id,
        purpose="login_mfa",
        channel="totp",
        consumed_at=None
    ).update({"consumed_at": now})
    db.session.add(challenge)
    db.session.commit()
    return challenge


def _consume_totp_code(user_id, secret, submitted_code):
    totp = pyotp.TOTP(secret)
    current_counter = totp.timecode(utc_now())
    secret_hash = hashlib.sha256(secret.encode("ascii")).hexdigest()
    matching_counters = [
        counter
        for counter in range(current_counter - 1, current_counter + 2)
        if hmac.compare_digest(
            totp.at(counter * totp.interval),
            submitted_code
        )
    ]
    if not matching_counters:
        return False
    if TotpReplay.query.filter(
        TotpReplay.user_id == user_id,
        TotpReplay.secret_hash == secret_hash,
        TotpReplay.counter.in_(matching_counters)
    ).first() is not None:
        return False

    TotpReplay.query.filter(
        TotpReplay.user_id == user_id,
        TotpReplay.secret_hash == secret_hash,
        TotpReplay.counter < current_counter - 2
    ).delete(synchronize_session=False)
    try:
        with db.session.begin_nested():
            db.session.add_all([
                TotpReplay(
                    user_id=user_id,
                    secret_hash=secret_hash,
                    counter=counter
                )
                for counter in matching_counters
            ])
            db.session.flush()
    except IntegrityError:
        return False
    return True


def _recovery_code_hash(code):
    pepper = os.environ.get("CYBERSOS_RECOVERY_PEPPER")
    if not pepper:
        if os.environ.get("CYBERSOS_ENV", "").casefold() == "production":
            raise RuntimeError("CYBERSOS_RECOVERY_PEPPER must be configured in production.")
        pepper = str(current_app.config["JWT_SECRET_KEY"])
    return hmac.new(
        pepper.encode("utf-8"),
        code.upper().encode("utf-8"),
        hashlib.sha256
    ).hexdigest()


def _valid_password(password):
    return (
        isinstance(password, str)
        and 12 <= len(password) <= 128
        and re.search(r"[A-Z]", password)
        and re.search(r"[a-z]", password)
        and re.search(r"\d", password)
        and re.search(r"[^A-Za-z0-9]", password)
    )


def _webauthn_server():
    rp_id = os.environ.get("CYBERSOS_WEBAUTHN_RP_ID", "").strip()
    origins = {
        origin.strip()
        for origin in os.environ.get("CYBERSOS_WEBAUTHN_ORIGINS", "").split(",")
        if origin.strip()
    }
    if not rp_id or not origins:
        return None
    rp = PublicKeyCredentialRpEntity(id=rp_id, name="CyberSOS")
    return Fido2Server(
        rp,
        verify_origin=lambda origin: origin in origins,
        verify_top_origin=reject_cross_origin
    )


def _fido_json(value):
    if isinstance(value, bytes):
        return websafe_encode(value)
    if isinstance(value, Enum):
        return value.value
    if isinstance(value, Mapping):
        return {key: _fido_json(item) for key, item in value.items()}
    if isinstance(value, (list, tuple)):
        return [_fido_json(item) for item in value]
    return value


def _create_authenticated_session(user):
    access_token = create_access_token(identity=str(user.id))
    token_id = decode_token(access_token)["jti"]
    device_name = re.sub(
        r"[\x00-\x1f\x7f]",
        "",
        request.headers.get("X-Device-Name", "")
    ).strip()[:100] or "Android device"
    known_device = AuthSession.query.filter_by(
        user_id=user.id,
        device_name=device_name
    ).first() is not None
    db.session.add(AuthSession(
        jti=token_id,
        user_id=user.id,
        device_name=device_name
    ))
    _record_security_event("login_succeeded", user.id)
    if not known_device:
        _record_security_event("new_device_login", user.id, device_name)
    db.session.commit()
    if not known_device:
        _notify_verified_contacts(
            user.id,
            "A new device signed in to your CyberSOS account. "
            "If this wasn't you, secure your account."
        )
    return access_token, token_id


@auth_bp.route("/login", methods=["POST"])
@limiter.limit("10 per minute")
def login():
    data = request.get_json(silent=True)

    if not isinstance(data, dict):
        return jsonify({
            "success": False,
            "message": "Valid JSON data is required."
        }), 400

    email = data.get("email", "")
    password = data.get("password", "")

    if (
        not isinstance(email, str)
        or not isinstance(password, str)
        or not email.strip()
        or not password
    ):
        return jsonify({
            "success": False,
            "message": "Invalid credentials."
        }), 400

    email = email.strip().lower()
    user = User.query.filter_by(email=email).first()
    if not user or not user.check_password(password):
        if user is not None:
            profile = db.session.get(AccountSecurity, user.id)
            if profile is not None:
                profile.failed_login_attempts += 1
                if profile.failed_login_attempts >= 5:
                    profile.locked_until = utc_now() + timedelta(minutes=15)
        _record_security_event("login_failed", user.id if user else None)
        db.session.commit()
        profile = db.session.get(AccountSecurity, user.id) if user else None
        if profile and profile.locked_until and not utc_expired(profile.locked_until):
            return jsonify({
                "success": False,
                "message": "Sign-in is temporarily locked. Try again later."
            }), 429
        return jsonify({
            "success": False,
            "message": "Invalid email or password."
        }), 401

    security = db.session.get(AccountSecurity, user.id)
    if (
        security is None
        or not security.email_verified
        or not security.phone_verified
        or not security.phone_e164
    ):
        return jsonify({
            "success": False,
            "code": "contact_verification_required",
            "message": "Verify your email and phone before signing in."
        }), 403

    now = utc_now()
    if security.locked_until and not utc_expired(security.locked_until, now):
        return jsonify({
            "success": False,
            "message": "Sign-in is temporarily locked. Try again later."
        }), 429

    requested_channel = data.get("channel")
    if requested_channel is None:
        requested_channel = "totp" if security.totp_enabled else "email"
    if requested_channel == "totp":
        if not security.totp_enabled or not security.totp_secret_encrypted:
            return jsonify({
                "success": False,
                "message": "Authenticator verification is not enabled."
            }), 400
        challenge = _create_totp_challenge(user.id)
    elif requested_channel == "email" and security.email_verified:
        try:
            challenge = issue_otp(
                "login_mfa", "email", user.email, user_id=user.id
            )
        except (OtpError, DeliveryError) as error:
            status = error.status_code if isinstance(error, OtpError) else 503
            return jsonify({"success": False, "message": str(error)}), status
    elif requested_channel == "sms" and security.phone_verified:
        try:
            challenge = issue_otp(
                "login_mfa", "sms", security.phone_e164, user_id=user.id
            )
        except (OtpError, DeliveryError) as error:
            status = error.status_code if isinstance(error, OtpError) else 503
            return jsonify({"success": False, "message": str(error)}), status
    elif requested_channel == "recovery":
        challenge = AuthChallenge(
            id=str(uuid.uuid4()),
            purpose="login_mfa",
            channel="recovery",
            user_id=user.id,
            created_at=now,
            expires_at=now + timedelta(minutes=5),
            resend_after=now + timedelta(seconds=60)
        )
        db.session.add(challenge)
        db.session.commit()
    else:
        return jsonify({
            "success": False,
            "message": "Choose a verified MFA method."
        }), 400

    return jsonify({
        "success": True,
        "message": "Complete multi-factor verification.",
        "mfa_required": True,
        "challenge_id": challenge.id,
        "channel": challenge.channel,
        "expires_in": 300,
        "resend_after": 60
    }), 202


@auth_bp.route("/login/mfa/verify", methods=["POST"])
@limiter.limit("10 per minute")
def verify_login_mfa():
    data = request.get_json(silent=True)
    challenge_id = data.get("challenge_id") if isinstance(data, dict) else None
    code = data.get("code") if isinstance(data, dict) else None
    if (
        not isinstance(challenge_id, str)
        or not isinstance(code, str)
        or not re.fullmatch(r"[A-Za-z0-9-]{6,64}", code)
    ):
        return jsonify({"success": False, "message": "Invalid MFA verification request."}), 400

    challenge = db.session.get(AuthChallenge, challenge_id)
    if (
        challenge is None
        or challenge.purpose != "login_mfa"
        or challenge.user_id is None
    ):
        return jsonify({"success": False, "message": "MFA challenge was not found."}), 404
    if challenge.consumed_at is not None or utc_expired(challenge.expires_at):
        if challenge.consumed_at is None:
            challenge.consumed_at = utc_now()
            db.session.commit()
        return jsonify({"success": False, "message": "MFA challenge has expired."}), 410

    user = db.session.get(User, challenge.user_id)
    security = db.session.get(AccountSecurity, challenge.user_id)
    if user is None or security is None:
        return jsonify({"success": False, "message": "MFA challenge is no longer valid."}), 410

    if challenge.channel in ("email", "sms"):
        try:
            verify_otp(challenge, code)
        except OtpError as error:
            return jsonify({"success": False, "message": str(error)}), error.status_code
    elif challenge.channel == "totp":
        if challenge.attempts >= 5:
            challenge.consumed_at = utc_now()
            db.session.commit()
            return jsonify({"success": False, "message": "Too many incorrect MFA attempts."}), 429
        challenge.attempts += 1
        try:
            secret = _totp_fernet().decrypt(
                security.totp_secret_encrypted
            ).decode("ascii")
        except (InvalidToken, UnicodeDecodeError, TypeError) as error:
            current_app.logger.error("Stored TOTP secret could not be decrypted.")
            raise RuntimeError("Authenticator verification is unavailable.") from error
        if not _consume_totp_code(user.id, secret, code):
            if challenge.attempts >= 5:
                challenge.consumed_at = utc_now()
            db.session.commit()
            return jsonify({"success": False, "message": "Authenticator code is incorrect."}), 400
        challenge.consumed_at = utc_now()
        db.session.commit()
    elif challenge.channel == "recovery":
        if challenge.attempts >= 5:
            challenge.consumed_at = utc_now()
            db.session.commit()
            return jsonify({"success": False, "message": "Too many incorrect MFA attempts."}), 429
        challenge.attempts += 1
        recovery = RecoveryCode.query.filter_by(
            user_id=user.id,
            code_hash=_recovery_code_hash(code),
            used_at=None
        ).first()
        if recovery is None:
            if challenge.attempts >= 5:
                challenge.consumed_at = utc_now()
            db.session.commit()
            return jsonify({"success": False, "message": "Recovery code is invalid or already used."}), 400
        recovery.used_at = utc_now()
        challenge.consumed_at = utc_now()
        db.session.commit()
    else:
        return jsonify({"success": False, "message": "Unsupported MFA method."}), 400

    security.failed_login_attempts = 0
    security.locked_until = None
    access_token, token_id = _create_authenticated_session(user)

    return jsonify({
        "success": True,
        "message": "Login successful.",
        "access_token": access_token,
        "user": user.to_dict(),
        "session_id": token_id
    }), 200


@auth_bp.route("/mfa/totp/setup", methods=["POST"])
@limiter.limit("10 per minute")
@jwt_required()
def setup_totp():
    user_id = int(get_jwt_identity())
    user = db.session.get(User, user_id)
    profile = db.session.get(AccountSecurity, user_id)
    data = request.get_json(silent=True)
    password = data.get("password") if isinstance(data, dict) else None
    if user is None or profile is None or not isinstance(password, str) or not user.check_password(password):
        return jsonify({"success": False, "message": "Re-enter your password to set up an authenticator."}), 401
    if profile.totp_enabled:
        return jsonify({"success": False, "message": "Authenticator MFA is already enabled."}), 409

    secret = pyotp.random_base32()
    profile.totp_pending_secret_encrypted = _totp_fernet().encrypt(secret.encode("ascii"))
    now = utc_now()
    AuthChallenge.query.filter_by(
        user_id=user_id,
        purpose="totp_setup",
        consumed_at=None
    ).update({"consumed_at": now})
    challenge = AuthChallenge(
        id=str(uuid.uuid4()),
        purpose="totp_setup",
        channel="totp",
        user_id=user_id,
        created_at=now,
        expires_at=now + timedelta(minutes=5),
        resend_after=now + timedelta(seconds=60)
    )
    db.session.add(challenge)
    db.session.commit()
    provisioning_uri = pyotp.TOTP(secret).provisioning_uri(
        name=user.email,
        issuer_name="CyberSOS"
    )
    return jsonify({
        "success": True,
        "message": "Scan the provisioning code and verify a current code to enable MFA.",
        "provisioning_uri": provisioning_uri,
        "challenge_id": challenge.id,
        "expires_in": 300
    }), 200


@auth_bp.route("/mfa/totp/verify", methods=["POST"])
@limiter.limit("10 per minute")
@jwt_required()
def verify_totp_setup():
    user_id = int(get_jwt_identity())
    profile = db.session.get(AccountSecurity, user_id)
    data = request.get_json(silent=True)
    code = data.get("code") if isinstance(data, dict) else None
    challenge_id = data.get("challenge_id") if isinstance(data, dict) else None
    if profile is None or not profile.totp_pending_secret_encrypted:
        return jsonify({"success": False, "message": "No authenticator setup is pending."}), 409
    challenge = db.session.get(AuthChallenge, challenge_id) if isinstance(challenge_id, str) else None
    if (
        challenge is None
        or challenge.user_id != user_id
        or challenge.purpose != "totp_setup"
        or challenge.consumed_at is not None
    ):
        return jsonify({"success": False, "message": "Authenticator setup challenge is invalid or expired."}), 410
    if utc_expired(challenge.expires_at):
        challenge.consumed_at = utc_now()
        db.session.commit()
        return jsonify({"success": False, "message": "Authenticator setup challenge has expired."}), 410
    if not isinstance(code, str) or not re.fullmatch(r"\d{6}", code):
        return jsonify({"success": False, "message": "Enter a valid six-digit authenticator code."}), 400
    try:
        secret = _totp_fernet().decrypt(profile.totp_pending_secret_encrypted).decode("ascii")
    except (InvalidToken, UnicodeDecodeError) as error:
        raise RuntimeError("Authenticator setup data could not be decrypted.") from error
    challenge.attempts += 1
    if not _consume_totp_code(user_id, secret, code):
        if challenge.attempts >= 5:
            challenge.consumed_at = utc_now()
        db.session.commit()
        return jsonify({"success": False, "message": "Authenticator code is incorrect."}), 400

    profile.totp_secret_encrypted = profile.totp_pending_secret_encrypted
    profile.totp_pending_secret_encrypted = None
    profile.totp_enabled = True
    challenge.consumed_at = utc_now()
    _record_security_event("totp_enabled", user_id)
    db.session.commit()
    _notify_verified_contacts(
        user_id,
        "Authenticator MFA was enabled for your CyberSOS account."
    )
    return jsonify({"success": True, "message": "Authenticator MFA enabled."}), 200


@auth_bp.route("/mfa/totp/disable", methods=["POST"])
@limiter.limit("10 per minute")
@jwt_required()
def disable_totp():
    user_id = int(get_jwt_identity())
    user = db.session.get(User, user_id)
    profile = db.session.get(AccountSecurity, user_id)
    data = request.get_json(silent=True)
    password = data.get("password") if isinstance(data, dict) else None
    code = data.get("code") if isinstance(data, dict) else None
    if (
        user is None
        or profile is None
        or not isinstance(password, str)
        or not user.check_password(password)
    ):
        return jsonify({"success": False, "message": "Password verification failed."}), 401
    if not profile.totp_enabled or not profile.totp_secret_encrypted:
        return jsonify({"success": False, "message": "Authenticator MFA is not enabled."}), 409
    if not isinstance(code, str) or not re.fullmatch(r"\d{6}", code):
        return jsonify({"success": False, "message": "Enter a valid authenticator code."}), 400
    try:
        secret = _totp_fernet().decrypt(profile.totp_secret_encrypted).decode("ascii")
    except (InvalidToken, UnicodeDecodeError) as error:
        raise RuntimeError("Stored authenticator data could not be decrypted.") from error
    if not _consume_totp_code(user_id, secret, code):
        return jsonify({"success": False, "message": "Authenticator code is incorrect."}), 401

    profile.totp_secret_encrypted = None
    profile.totp_pending_secret_encrypted = None
    profile.totp_enabled = False
    _record_security_event("totp_disabled", user_id)
    db.session.commit()
    _notify_verified_contacts(
        user_id,
        "Authenticator MFA was disabled for your CyberSOS account."
    )
    return jsonify({"success": True, "message": "Authenticator MFA disabled."}), 200


@auth_bp.route("/password/reset/request", methods=["POST"])
@limiter.limit("5 per hour")
def request_password_reset():
    data = request.get_json(silent=True)
    email = data.get("email") if isinstance(data, dict) else None
    if not isinstance(email, str):
        return jsonify({"success": False, "message": "Valid email is required."}), 400
    user = User.query.filter_by(email=email.strip().lower()).first()
    profile = db.session.get(AccountSecurity, user.id) if user else None
    if user and profile and profile.email_verified:
        try:
            issue_otp("password_reset", "email", user.email, user_id=user.id)
        except (OtpError, DeliveryError):
            current_app.logger.warning("Password reset delivery failed.")
    return jsonify({
        "success": True,
        "message": "If the account is eligible, password reset instructions have been sent."
    }), 200


@auth_bp.route("/password/reset/complete", methods=["POST"])
@limiter.limit("5 per hour")
def complete_password_reset():
    data = request.get_json(silent=True)
    if not isinstance(data, dict):
        return jsonify({"success": False, "message": "Valid JSON data is required."}), 400
    email = data.get("email")
    code = data.get("code")
    new_password = data.get("new_password")
    if (
        not isinstance(email, str)
        or not isinstance(code, str)
        or not re.fullmatch(r"\d{6}", code)
        or not _valid_password(new_password)
    ):
        return jsonify({"success": False, "message": "Invalid reset request or weak password."}), 400
    user = User.query.filter_by(email=email.strip().lower()).first()
    if user is None:
        return jsonify({"success": False, "message": "Reset request is invalid or expired."}), 400
    challenge = AuthChallenge.query.filter_by(
        user_id=user.id,
        purpose="password_reset",
        channel="email",
        consumed_at=None
    ).order_by(AuthChallenge.created_at.desc()).first()
    if challenge is None:
        return jsonify({"success": False, "message": "Reset request is invalid or expired."}), 400
    try:
        verify_otp(challenge, code)
    except OtpError as error:
        return jsonify({"success": False, "message": str(error)}), error.status_code
    history = PasswordHistory.query.filter_by(user_id=user.id).order_by(
        PasswordHistory.created_at.desc()
    ).limit(5).all()
    if user.check_password(new_password) or any(
        check_password_hash(entry.password_hash, new_password) for entry in history
    ):
        return jsonify({"success": False, "message": "Password was recently used."}), 400

    previous_hash = user.password_hash
    user.password_hash = generate_password_hash(new_password)
    db.session.add(PasswordHistory(
        user_id=user.id,
        password_hash=previous_hash
    ))
    db.session.add(PasswordHistory(
        user_id=user.id,
        password_hash=user.password_hash
    ))
    for session in AuthSession.query.filter_by(user_id=user.id, revoked_at=None).all():
        _revoke_session(session.jti)
    _record_security_event("password_reset", user.id)
    db.session.commit()
    _notify_verified_contacts(
        user.id,
        "Your CyberSOS password was reset. If this wasn't you, secure your account."
    )
    return jsonify({"success": True, "message": "Password reset successful. Sign in again."}), 200


@auth_bp.route("/password/change", methods=["POST"])
@limiter.limit("10 per minute")
@jwt_required()
def change_password():
    user_id = int(get_jwt_identity())
    user = db.session.get(User, user_id)
    profile = db.session.get(AccountSecurity, user_id)
    data = request.get_json(silent=True)
    old_password = data.get("current_password") if isinstance(data, dict) else None
    new_password = data.get("new_password") if isinstance(data, dict) else None
    totp_code = data.get("totp_code") if isinstance(data, dict) else None
    if user is None or not isinstance(old_password, str) or not user.check_password(old_password):
        return jsonify({"success": False, "message": "Current password is incorrect."}), 401
    if not _valid_password(new_password):
        return jsonify({"success": False, "message": "New password does not meet the strength requirements."}), 400
    if profile and profile.totp_enabled:
        if not isinstance(totp_code, str) or not re.fullmatch(r"\d{6}", totp_code):
            return jsonify({"success": False, "message": "Authenticator verification is required."}), 401
        try:
            secret = _totp_fernet().decrypt(profile.totp_secret_encrypted).decode("ascii")
        except (InvalidToken, UnicodeDecodeError, TypeError) as error:
            raise RuntimeError("Stored authenticator data could not be decrypted.") from error
        if not _consume_totp_code(user_id, secret, totp_code):
            return jsonify({"success": False, "message": "Authenticator code is incorrect."}), 401
    history = PasswordHistory.query.filter_by(user_id=user_id).order_by(
        PasswordHistory.created_at.desc()
    ).limit(5).all()
    if user.check_password(new_password) or any(
        check_password_hash(entry.password_hash, new_password) for entry in history
    ):
        return jsonify({"success": False, "message": "Password was recently used."}), 400
    previous_hash = user.password_hash
    user.password_hash = generate_password_hash(new_password)
    db.session.add(PasswordHistory(
        user_id=user_id,
        password_hash=previous_hash
    ))
    db.session.add(PasswordHistory(
        user_id=user_id,
        password_hash=user.password_hash
    ))
    current_jti = get_jwt()["jti"]
    for session in AuthSession.query.filter_by(user_id=user_id, revoked_at=None).all():
        if session.jti != current_jti:
            _revoke_session(session.jti)
    _record_security_event("password_changed", user_id)
    db.session.commit()
    _notify_verified_contacts(
        user_id,
        "Your CyberSOS password was changed. If this wasn't you, secure your account."
    )
    return jsonify({"success": True, "message": "Password changed. Other sessions were revoked."}), 200


@auth_bp.route("/recovery-codes", methods=["POST"])
@limiter.limit("5 per hour")
@jwt_required()
def generate_recovery_codes():
    user_id = int(get_jwt_identity())
    user = db.session.get(User, user_id)
    profile = db.session.get(AccountSecurity, user_id)
    data = request.get_json(silent=True)
    password = data.get("password") if isinstance(data, dict) else None
    totp_code = data.get("totp_code") if isinstance(data, dict) else None
    if user is None or not isinstance(password, str) or not user.check_password(password):
        return jsonify({"success": False, "message": "Password verification failed."}), 401
    if profile and profile.totp_enabled:
        if not isinstance(totp_code, str) or not re.fullmatch(r"\d{6}", totp_code):
            return jsonify({"success": False, "message": "Authenticator verification is required."}), 401
        try:
            secret = _totp_fernet().decrypt(profile.totp_secret_encrypted).decode("ascii")
        except (InvalidToken, UnicodeDecodeError, TypeError) as error:
            raise RuntimeError("Stored authenticator data could not be decrypted.") from error
        if not _consume_totp_code(user_id, secret, totp_code):
            return jsonify({"success": False, "message": "Authenticator code is incorrect."}), 401

    RecoveryCode.query.filter_by(user_id=user_id).delete()
    codes = []
    for _ in range(10):
        raw = secrets.token_hex(8).upper()
        codes.append("-".join(raw[index:index + 4] for index in range(0, 16, 4)))
    for code in codes:
        db.session.add(RecoveryCode(
            user_id=user_id,
            code_hash=_recovery_code_hash(code)
        ))
    _record_security_event("recovery_codes_regenerated", user_id)
    db.session.commit()
    _notify_verified_contacts(
        user_id,
        "Recovery codes for your CyberSOS account were regenerated."
    )
    return jsonify({
        "success": True,
        "message": "Store these recovery codes securely. They will not be shown again.",
        "recovery_codes": codes
    }), 201


@auth_bp.route("/security", methods=["GET"])
@jwt_required()
def get_security_overview():
    user_id = int(get_jwt_identity())
    user = db.session.get(User, user_id)
    profile = db.session.get(AccountSecurity, user_id)
    if user is None or profile is None:
        return jsonify({"success": False, "message": "Account security profile was not found."}), 404
    phone = profile.phone_e164
    masked_phone = f"{phone[:3]}{'*' * max(0, len(phone) - 5)}{phone[-2:]}" if phone else None
    return jsonify({
        "success": True,
        "email": user.email,
        "email_verified": profile.email_verified,
        "phone": masked_phone,
        "phone_verified": profile.phone_verified,
        "totp_enabled": profile.totp_enabled,
        "recovery_codes_remaining": RecoveryCode.query.filter_by(
            user_id=user_id,
            used_at=None
        ).count(),
        "passkeys_count": PasskeyCredential.query.filter_by(
            user_id=user_id,
            revoked_at=None
        ).count(),
        "passkeys_available": _webauthn_server() is not None
    }), 200


@auth_bp.route("/passkeys/availability", methods=["GET"])
@limiter.limit("30 per minute")
def passkey_availability():
    return jsonify({
        "success": True,
        "available": _webauthn_server() is not None
    }), 200


@auth_bp.route("/security/events", methods=["GET"])
@jwt_required()
def list_security_events():
    user_id = int(get_jwt_identity())
    events = SecurityEvent.query.filter_by(user_id=user_id).order_by(
        SecurityEvent.created_at.desc()
    ).limit(100).all()
    return jsonify({
        "success": True,
        "events": [{
            "event": event.event_type,
            "details": event.details,
            "created_at": event.created_at.isoformat()
        } for event in events]
    }), 200


@auth_bp.route("/passkeys/register/options", methods=["POST"])
@limiter.limit("5 per minute")
@jwt_required()
def passkey_registration_options():
    user_id = int(get_jwt_identity())
    user = db.session.get(User, user_id)
    profile = db.session.get(AccountSecurity, user_id)
    data = request.get_json(silent=True)
    password = data.get("password") if isinstance(data, dict) else None
    server = _webauthn_server()
    if server is None:
        return jsonify({
            "success": False,
            "message": "Passkeys require CYBERSOS_WEBAUTHN_RP_ID and CYBERSOS_WEBAUTHN_ORIGINS."
        }), 503
    if user is None or profile is None or not isinstance(password, str) or not user.check_password(password):
        return jsonify({"success": False, "message": "Re-enter your password to register a passkey."}), 401
    credentials = [
        AttestedCredentialData(bytes(record.public_key))
        for record in PasskeyCredential.query.filter_by(
            user_id=user_id,
            revoked_at=None
        ).all()
    ]
    options, state = server.register_begin(
        PublicKeyCredentialUserEntity(
            id=hmac.new(
                str(current_app.config["JWT_SECRET_KEY"]).encode("utf-8"),
                f"webauthn-user:{user_id}".encode("utf-8"),
                hashlib.sha256
            ).digest(),
            name=user.email,
            display_name=user.name
        ),
        credentials=credentials,
        resident_key_requirement=ResidentKeyRequirement.REQUIRED,
        user_verification=UserVerificationRequirement.REQUIRED
    )
    challenge = PasskeyChallenge(
        id=str(uuid.uuid4()),
        user_id=user_id,
        purpose="register",
        state_json=json.dumps(state),
        created_at=utc_now(),
        expires_at=utc_now() + timedelta(minutes=5)
    )
    db.session.add(challenge)
    db.session.commit()
    return jsonify({
        "success": True,
        "challenge_id": challenge.id,
        "public_key": _fido_json(options.public_key),
        "expires_in": 300
    }), 200


@auth_bp.route("/passkeys/register/complete", methods=["POST"])
@limiter.limit("5 per minute")
@jwt_required()
def complete_passkey_registration():
    user_id = int(get_jwt_identity())
    data = request.get_json(silent=True)
    challenge_id = data.get("challenge_id") if isinstance(data, dict) else None
    credential = data.get("credential") if isinstance(data, dict) else None
    if not isinstance(challenge_id, str) or not isinstance(credential, dict):
        return jsonify({"success": False, "message": "Invalid passkey registration response."}), 400
    challenge = db.session.get(PasskeyChallenge, challenge_id)
    if (
        challenge is None
        or challenge.user_id != user_id
        or challenge.purpose != "register"
        or challenge.consumed_at is not None
    ):
        return jsonify({"success": False, "message": "Passkey challenge is invalid or already used."}), 410
    if utc_expired(challenge.expires_at):
        challenge.consumed_at = utc_now()
        db.session.commit()
        return jsonify({"success": False, "message": "Passkey challenge has expired."}), 410
    challenge.consumed_at = utc_now()
    db.session.commit()

    server = _webauthn_server()
    if server is None:
        return jsonify({"success": False, "message": "Passkeys are not configured."}), 503
    try:
        auth_data = server.register_complete(
            json.loads(challenge.state_json),
            credential
        )
    except (ValueError, TypeError, KeyError):
        current_app.logger.info("Passkey registration response rejected.")
        return jsonify({"success": False, "message": "Passkey registration could not be verified."}), 400
    credential_data = auth_data.credential_data
    credential_id = websafe_encode(credential_data.credential_id)
    db.session.add(PasskeyCredential(
        credential_id=credential_id,
        user_id=user_id,
        public_key=bytes(credential_data),
        sign_count=auth_data.counter,
        name="Passkey"
    ))
    _record_security_event("passkey_registered", user_id)
    try:
        db.session.commit()
    except IntegrityError:
        db.session.rollback()
        return jsonify({"success": False, "message": "This passkey is already registered."}), 409
    _notify_verified_contacts(
        user_id,
        "A passkey was added to your CyberSOS account."
    )
    return jsonify({"success": True, "message": "Passkey registered."}), 201


@auth_bp.route("/passkeys/login/options", methods=["POST"])
@limiter.limit("10 per minute")
def passkey_login_options():
    server = _webauthn_server()
    if server is None:
        return jsonify({
            "success": False,
            "message": "Passkeys require CYBERSOS_WEBAUTHN_RP_ID and CYBERSOS_WEBAUTHN_ORIGINS."
        }), 503
    options, state = server.authenticate_begin(
        user_verification=UserVerificationRequirement.REQUIRED
    )
    challenge = PasskeyChallenge(
        id=str(uuid.uuid4()),
        purpose="login",
        state_json=json.dumps(state),
        created_at=utc_now(),
        expires_at=utc_now() + timedelta(minutes=5)
    )
    db.session.add(challenge)
    db.session.commit()
    return jsonify({
        "success": True,
        "challenge_id": challenge.id,
        "public_key": _fido_json(options.public_key),
        "expires_in": 300
    }), 200


@auth_bp.route("/passkeys/login/complete", methods=["POST"])
@limiter.limit("10 per minute")
def complete_passkey_login():
    data = request.get_json(silent=True)
    challenge_id = data.get("challenge_id") if isinstance(data, dict) else None
    credential = data.get("credential") if isinstance(data, dict) else None
    if not isinstance(challenge_id, str) or not isinstance(credential, dict):
        return jsonify({"success": False, "message": "Invalid passkey authentication response."}), 400
    challenge = db.session.get(PasskeyChallenge, challenge_id)
    if (
        challenge is None
        or challenge.purpose != "login"
        or challenge.consumed_at is not None
    ):
        return jsonify({"success": False, "message": "Passkey challenge is invalid or already used."}), 410
    if utc_expired(challenge.expires_at):
        challenge.consumed_at = utc_now()
        db.session.commit()
        return jsonify({"success": False, "message": "Passkey challenge has expired."}), 410

    credential_id = credential.get("id")
    if not isinstance(credential_id, str):
        return jsonify({"success": False, "message": "Passkey credential ID is missing."}), 400
    stored = PasskeyCredential.query.filter_by(
        credential_id=credential_id,
        revoked_at=None
    ).first()
    if stored is None:
        challenge.consumed_at = utc_now()
        db.session.commit()
        return jsonify({"success": False, "message": "Passkey authentication failed."}), 401

    user = db.session.get(User, stored.user_id)
    profile = db.session.get(AccountSecurity, stored.user_id)
    if (
        user is None
        or profile is None
        or not profile.email_verified
        or not profile.phone_verified
    ):
        challenge.consumed_at = utc_now()
        db.session.commit()
        return jsonify({"success": False, "message": "Passkey authentication failed."}), 401

    credentials = [
        AttestedCredentialData(bytes(record.public_key))
        for record in PasskeyCredential.query.filter_by(
            user_id=user.id,
            revoked_at=None
        ).all()
    ]
    challenge.consumed_at = utc_now()
    db.session.commit()
    server = _webauthn_server()
    if server is None:
        return jsonify({"success": False, "message": "Passkeys are not configured."}), 503
    try:
        verified_credential = server.authenticate_complete(
            json.loads(challenge.state_json),
            credentials,
            credential
        )
    except (ValueError, TypeError, KeyError):
        _record_security_event("passkey_login_failed", user.id)
        db.session.commit()
        return jsonify({"success": False, "message": "Passkey authentication failed."}), 401

    if (
        verified_credential.counter
        and stored.sign_count
        and verified_credential.counter <= stored.sign_count
    ):
        stored.revoked_at = utc_now()
        _record_security_event("passkey_counter_replay", user.id)
        db.session.commit()
        return jsonify({
            "success": False,
            "message": "Passkey was revoked due to an invalid signature counter."
        }), 401
    stored.sign_count = verified_credential.counter
    access_token, session_id = _create_authenticated_session(user)
    return jsonify({
        "success": True,
        "message": "Login successful.",
        "access_token": access_token,
        "user": user.to_dict(),
        "session_id": session_id
    }), 200


@auth_bp.route("/passkeys", methods=["GET"])
@jwt_required()
def list_passkeys():
    user_id = int(get_jwt_identity())
    credentials = PasskeyCredential.query.filter_by(
        user_id=user_id,
        revoked_at=None
    ).order_by(PasskeyCredential.created_at.desc()).all()
    return jsonify({
        "success": True,
        "passkeys": [{
            "id": credential.credential_id,
            "name": credential.name,
            "created_at": credential.created_at.isoformat()
        } for credential in credentials]
    }), 200


@auth_bp.route("/passkeys/<credential_id>", methods=["DELETE"])
@limiter.limit("10 per minute")
@jwt_required()
def revoke_passkey(credential_id):
    user_id = int(get_jwt_identity())
    credential = db.session.get(PasskeyCredential, credential_id)
    if credential is None or credential.user_id != user_id or credential.revoked_at is not None:
        return jsonify({"success": False, "message": "Passkey was not found."}), 404
    credential.revoked_at = utc_now()
    _record_security_event("passkey_revoked", user_id)
    db.session.commit()
    _notify_verified_contacts(
        user_id,
        "A passkey was removed from your CyberSOS account."
    )
    return jsonify({"success": True, "message": "Passkey revoked."}), 200


# ==========================================
# 3. GET LOGGED-IN USER
# ==========================================

@auth_bp.route("/me", methods=["GET"])
@jwt_required()
def get_current_user():

    user_id = get_jwt_identity()

    if not isinstance(user_id, str) or not user_id.isdecimal():
        return jsonify({
            "success": False,
            "message": "Authorization token is invalid."
        }), 401

    user = db.session.get(User, int(user_id))

    if not user:
        return jsonify({
            "success": False,
            "message": "User not found."
        }), 404

    session = db.session.get(AuthSession, get_jwt()["jti"])
    if session is not None and session.revoked_at is None:
        session.last_seen_at = utc_now()
        db.session.commit()

    return jsonify({
        "success": True,
        "user": user.to_dict()
    }), 200


@auth_bp.route("/logout", methods=["POST"])
@limiter.limit("10 per minute")
@jwt_required()
def logout():
    token_id = get_jwt()["jti"]
    _revoke_session(token_id)
    db.session.commit()

    return jsonify({
        "success": True,
        "message": "Logout successful."
    }), 200


def _revoke_session(token_id):
    if db.session.get(TokenBlocklist, token_id) is None:
        db.session.add(TokenBlocklist(jti=token_id))
    session = db.session.get(AuthSession, token_id)
    if session is not None and session.revoked_at is None:
        session.revoked_at = utc_now()


@auth_bp.route("/sessions", methods=["GET"])
@jwt_required()
def list_sessions():
    user_id = int(get_jwt_identity())
    sessions = AuthSession.query.filter_by(
        user_id=user_id,
        revoked_at=None
    ).order_by(AuthSession.created_at.desc()).all()
    return jsonify({
        "success": True,
        "sessions": [{
            "session_id": session.jti,
            "device_name": session.device_name,
            "created_at": session.created_at.isoformat(),
            "last_seen_at": session.last_seen_at.isoformat(),
            "is_current": session.jti == get_jwt()["jti"]
        } for session in sessions]
    }), 200


@auth_bp.route("/sessions/<session_id>", methods=["DELETE"])
@limiter.limit("10 per minute")
@jwt_required()
def revoke_session(session_id):
    user_id = int(get_jwt_identity())
    session = db.session.get(AuthSession, session_id)
    if session is None or session.user_id != user_id:
        return jsonify({"success": False, "message": "Session was not found."}), 404
    _revoke_session(session_id)
    db.session.commit()
    return jsonify({"success": True, "message": "Session revoked."}), 200


@auth_bp.route("/logout-all", methods=["POST"])
@limiter.limit("5 per hour")
@jwt_required()
def logout_all():
    user_id = int(get_jwt_identity())
    sessions = AuthSession.query.filter_by(user_id=user_id, revoked_at=None).all()
    for session in sessions:
        _revoke_session(session.jti)
    db.session.commit()
    return jsonify({"success": True, "message": "All sessions revoked."}), 200
