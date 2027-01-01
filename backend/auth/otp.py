import hashlib
import hmac
import os
import secrets
import uuid
from datetime import timedelta

from flask import current_app

from backend.auth.models import AuthChallenge, utc_now
from backend.auth.providers import DeliveryError, send_email_otp, send_sms_otp
from backend.extensions import db


OTP_TTL = timedelta(minutes=5)
OTP_RESEND_COOLDOWN = timedelta(seconds=60)
OTP_MAX_ATTEMPTS = 5


class OtpError(Exception):
    def __init__(self, message, status_code=400):
        super().__init__(message)
        self.status_code = status_code


def _pepper():
    configured = os.environ.get("CYBERSOS_OTP_PEPPER")
    if configured:
        return configured.encode("utf-8")
    if os.environ.get("CYBERSOS_ENV", "").casefold() == "production":
        raise RuntimeError("CYBERSOS_OTP_PEPPER must be configured in production.")
    return str(current_app.config["JWT_SECRET_KEY"]).encode("utf-8")


def _digest(challenge_id, code):
    message = f"{challenge_id}:{code}".encode("utf-8")
    return hmac.new(_pepper(), message, hashlib.sha256).hexdigest()


def _now_aware(value):
    if value.tzinfo is None:
        return value.replace(tzinfo=utc_now().tzinfo)
    return value


def issue_otp(purpose, channel, destination, pending_registration_id=None, user_id=None):
    now = utc_now()
    previous = AuthChallenge.query.filter_by(
        purpose=purpose,
        channel=channel,
        pending_registration_id=pending_registration_id,
        user_id=user_id
    ).order_by(AuthChallenge.created_at.desc()).first()
    if previous is not None and _now_aware(previous.resend_after) > now:
        raise OtpError("Please wait before requesting another verification code.", 429)

    active = AuthChallenge.query.filter_by(
        purpose=purpose,
        channel=channel,
        pending_registration_id=pending_registration_id,
        user_id=user_id,
        consumed_at=None
    ).all()
    for challenge in active:
        challenge.consumed_at = now

    challenge_id = str(uuid.uuid4())
    code = f"{secrets.randbelow(1_000_000):06d}"
    challenge = AuthChallenge(
        id=challenge_id,
        purpose=purpose,
        channel=channel,
        pending_registration_id=pending_registration_id,
        user_id=user_id,
        code_hash=_digest(challenge_id, code),
        created_at=now,
        expires_at=now + OTP_TTL,
        resend_after=now + OTP_RESEND_COOLDOWN,
        attempts=0
    )
    db.session.add(challenge)
    db.session.commit()

    try:
        if channel == "email":
            send_email_otp(destination, code)
        elif channel == "sms":
            send_sms_otp(destination, code)
        else:
            raise ValueError("OTP delivery channel is not supported.")
    except DeliveryError:
        challenge.consumed_at = utc_now()
        db.session.commit()
        raise

    return challenge


def verify_otp(challenge, submitted_code):
    now = utc_now()
    if challenge.consumed_at is not None:
        raise OtpError("This verification code is no longer valid.")
    if _now_aware(challenge.expires_at) <= now:
        challenge.consumed_at = now
        db.session.commit()
        raise OtpError("This verification code has expired.", 410)
    if challenge.attempts >= OTP_MAX_ATTEMPTS:
        challenge.consumed_at = now
        db.session.commit()
        raise OtpError("Too many incorrect verification attempts.", 429)

    challenge.attempts += 1
    matches = hmac.compare_digest(
        challenge.code_hash or "",
        _digest(challenge.id, submitted_code)
    )
    if not matches:
        if challenge.attempts >= OTP_MAX_ATTEMPTS:
            challenge.consumed_at = now
        db.session.commit()
        raise OtpError("The verification code is incorrect.")

    challenge.consumed_at = now
    db.session.commit()
    return True
