import os
import uuid
import unittest
from datetime import timedelta
from unittest.mock import patch

import pyotp
from cryptography.fernet import Fernet
from flask_jwt_extended import create_access_token
from werkzeug.security import generate_password_hash

from backend.app import app
from backend.auth.providers import DeliveryError
from backend.auth.rate_limit import limiter
from backend.auth.models import (
    AccountSecurity,
    AuthChallenge,
    AuthSession,
    ContactChangeRequest,
    PasskeyChallenge,
    PasskeyCredential,
    PasswordHistory,
    PendingRegistration,
    RecoveryCode,
    SecurityEvent,
    TotpReplay,
    TokenBlocklist,
    User,
    utc_now
)
from backend.extensions import db


STRONG_PASSWORD = "StrongPassword42!"


class AuthenticationApiTests(unittest.TestCase):
    def setUp(self):
        self.client = app.test_client()
        self.email = f"{uuid.uuid4().hex}@example.test"
        self.phone = self.random_phone()
        self.user_ids = []
        self.pending_ids = []
        self.token_ids = []
        self.passkey_challenge_ids = []
        self.email_codes = []
        self.sms_codes = []
        self.previous_rate_limit_enabled = limiter.enabled
        self.previous_totp_key = os.environ.get("CYBERSOS_TOTP_ENCRYPTION_KEY")
        self.previous_webauthn_rp_id = os.environ.get("CYBERSOS_WEBAUTHN_RP_ID")
        self.previous_webauthn_origins = os.environ.get("CYBERSOS_WEBAUTHN_ORIGINS")
        limiter.enabled = False
        self.email_delivery = patch(
            "backend.auth.otp.send_email_otp",
            side_effect=lambda _recipient, code: self.email_codes.append(code)
        )
        self.sms_delivery = patch(
            "backend.auth.otp.send_sms_otp",
            side_effect=lambda _recipient, code: self.sms_codes.append(code)
        )
        self.email_delivery.start()
        self.sms_delivery.start()
        self.notifications = []
        self.notification_delivery = patch(
            "backend.auth.routes.send_security_notification",
            side_effect=lambda channel, recipient, message: self.notifications.append(
                (channel, recipient, message)
            )
        )
        self.notification_delivery.start()

    def tearDown(self):
        self.email_delivery.stop()
        self.sms_delivery.stop()
        self.notification_delivery.stop()
        with app.app_context():
            for challenge_id in self.passkey_challenge_ids:
                challenge = db.session.get(PasskeyChallenge, challenge_id)
                if challenge is not None:
                    db.session.delete(challenge)
            for pending_id in self.pending_ids:
                AuthChallenge.query.filter_by(
                    pending_registration_id=pending_id
                ).delete()
                pending = db.session.get(PendingRegistration, pending_id)
                if pending is not None:
                    db.session.delete(pending)
            for user_id in self.user_ids:
                ContactChangeRequest.query.filter_by(user_id=user_id).delete()
                AuthChallenge.query.filter_by(user_id=user_id).delete()
                AuthSession.query.filter_by(user_id=user_id).delete()
                RecoveryCode.query.filter_by(user_id=user_id).delete()
                TotpReplay.query.filter_by(user_id=user_id).delete()
                PasswordHistory.query.filter_by(user_id=user_id).delete()
                SecurityEvent.query.filter_by(user_id=user_id).delete()
                PasskeyCredential.query.filter_by(user_id=user_id).delete()
                PasskeyChallenge.query.filter_by(user_id=user_id).delete()
                profile = db.session.get(AccountSecurity, user_id)
                if profile is not None:
                    db.session.delete(profile)
                user = db.session.get(User, user_id)
                if user is not None:
                    db.session.delete(user)
            for token_id in self.token_ids:
                blocklisted = db.session.get(TokenBlocklist, token_id)
                if blocklisted is not None:
                    db.session.delete(blocklisted)
            db.session.commit()
        limiter.enabled = self.previous_rate_limit_enabled
        if self.previous_totp_key is None:
            os.environ.pop("CYBERSOS_TOTP_ENCRYPTION_KEY", None)
        else:
            os.environ["CYBERSOS_TOTP_ENCRYPTION_KEY"] = self.previous_totp_key
        if self.previous_webauthn_rp_id is None:
            os.environ.pop("CYBERSOS_WEBAUTHN_RP_ID", None)
        else:
            os.environ["CYBERSOS_WEBAUTHN_RP_ID"] = self.previous_webauthn_rp_id
        if self.previous_webauthn_origins is None:
            os.environ.pop("CYBERSOS_WEBAUTHN_ORIGINS", None)
        else:
            os.environ["CYBERSOS_WEBAUTHN_ORIGINS"] = self.previous_webauthn_origins

    def register_pending(self, email=None, phone=None):
        response = self.client.post(
            "/api/auth/register",
            json={
                "name": "CyberSOS Tester",
                "email": email or self.email,
                "phone_number": phone or self.phone,
                "password": STRONG_PASSWORD
            }
        )
        if response.status_code == 202:
            self.pending_ids.append(response.get_json()["registration_id"])
        return response

    @staticmethod
    def random_phone(prefix="+1555"):
        return f"{prefix}{uuid.uuid4().int % 10**10:010d}"

    def verify_registration(self, registration_id, channel, code):
        return self.client.post(
            "/api/auth/register/verify",
            json={
                "registration_id": registration_id,
                "channel": channel,
                "code": code
            }
        )

    def finish_registration(self, email=None, phone=None):
        address = email or self.email
        number = phone or self.phone
        response = self.register_pending(address, number)
        self.assertEqual(response.status_code, 202)
        registration_id = response.get_json()["registration_id"]
        self.assertEqual(
            self.verify_registration(registration_id, "email", self.email_codes[-1]).status_code,
            200
        )
        completed = self.verify_registration(
            registration_id,
            "sms",
            self.sms_codes[-1]
        )
        self.assertEqual(completed.status_code, 201, completed.get_json())
        with app.app_context():
            user = User.query.filter_by(email=address).one()
            self.user_ids.append(user.id)
        return user.id

    def finish_email_mfa(self, email=None, device_name=None, channel=None):
        credentials = {"email": email or self.email, "password": STRONG_PASSWORD}
        if channel is not None:
            credentials["channel"] = channel
        response = self.client.post(
            "/api/auth/login",
            json=credentials
        )
        self.assertEqual(response.status_code, 202, response.get_json())
        self.assertNotIn("access_token", response.get_json())
        headers = {"X-Device-Name": device_name} if device_name else None
        code = self.email_codes[-1] if response.get_json()["channel"] == "email" else self.sms_codes[-1]
        result = self.client.post(
            "/api/auth/login/mfa/verify",
            json={
                "challenge_id": response.get_json()["challenge_id"],
                "code": code
            },
            headers=headers
        )
        self.assertEqual(result.status_code, 200, result.get_json())
        token = result.get_json()["access_token"]
        self.token_ids.append(result.get_json()["session_id"])
        return token

    def test_passkey_availability_reflects_server_configuration(self):
        with patch.dict(os.environ, {
            "CYBERSOS_WEBAUTHN_RP_ID": "",
            "CYBERSOS_WEBAUTHN_ORIGINS": ""
        }):
            unavailable = self.client.get("/api/auth/passkeys/availability")
            self.assertEqual(unavailable.status_code, 200)
            self.assertFalse(unavailable.get_json()["available"])

        with patch.dict(os.environ, {
            "CYBERSOS_WEBAUTHN_RP_ID": "cybersos.example",
            "CYBERSOS_WEBAUTHN_ORIGINS": "https://cybersos.example"
        }):
            available = self.client.get("/api/auth/passkeys/availability")
            self.assertEqual(available.status_code, 200)
            self.assertTrue(available.get_json()["available"])

    def test_registration_requires_two_otp_verifications_before_activation(self):
        response = self.register_pending()
        self.assertEqual(response.status_code, 202)
        body = response.get_json()
        self.assertNotIn(self.email_codes[-1], response.get_data(as_text=True))
        self.assertNotIn(self.sms_codes[-1], response.get_data(as_text=True))
        registration_id = body["registration_id"]

        with app.app_context():
            self.assertIsNone(User.query.filter_by(email=self.email).first())

        email_verified = self.verify_registration(
            registration_id, "email", self.email_codes[-1]
        )
        self.assertEqual(email_verified.status_code, 200)
        self.assertFalse(email_verified.get_json()["registered"])
        with app.app_context():
            self.assertIsNone(User.query.filter_by(email=self.email).first())

        phone_verified = self.verify_registration(
            registration_id, "sms", self.sms_codes[-1]
        )
        self.assertEqual(phone_verified.status_code, 201)
        self.assertTrue(phone_verified.get_json()["registered"])
        with app.app_context():
            user = User.query.filter_by(email=self.email).one()
            self.user_ids.append(user.id)
            profile = db.session.get(AccountSecurity, user.id)
            self.assertTrue(profile.email_verified)
            self.assertTrue(profile.phone_verified)
            self.assertNotEqual(user.password_hash, STRONG_PASSWORD)
            self.assertTrue(user.check_password(STRONG_PASSWORD))

    def test_invalid_registration_and_duplicate_email_or_phone_are_rejected(self):
        invalid_email = self.register_pending("not-an-email", self.phone)
        self.assertEqual(invalid_email.status_code, 400)
        invalid_phone = self.register_pending(self.email, "5551234567")
        self.assertEqual(invalid_phone.status_code, 400)

        pending_phone = self.random_phone("+1666")
        first = self.register_pending(f"pending-{self.email}", pending_phone)
        self.assertEqual(first.status_code, 202)
        duplicate_pending = self.register_pending(
            f"other-{self.email}", pending_phone
        )
        self.assertEqual(duplicate_pending.status_code, 409)

        self.finish_registration()
        duplicate_email = self.register_pending(self.email, self.random_phone("+1666"))
        duplicate_phone = self.register_pending(
            f"other-{self.email}", self.phone
        )
        self.assertEqual(duplicate_email.status_code, 409)
        self.assertEqual(duplicate_phone.status_code, 409)

    def test_otp_expiry_attempt_limit_and_resend_cooldown(self):
        response = self.register_pending()
        registration_id = response.get_json()["registration_id"]
        immediate_resend = self.client.post(
            "/api/auth/register/resend",
            json={"registration_id": registration_id, "channel": "email"}
        )
        self.assertEqual(immediate_resend.status_code, 429)

        with app.app_context():
            challenge = AuthChallenge.query.filter_by(
                pending_registration_id=registration_id,
                purpose="registration_email"
            ).one()
            challenge.resend_after = utc_now() - timedelta(seconds=1)
            db.session.commit()
        resent = self.client.post(
            "/api/auth/register/resend",
            json={"registration_id": registration_id, "channel": "email"}
        )
        self.assertEqual(resent.status_code, 200)

        with app.app_context():
            challenge = AuthChallenge.query.filter_by(
                pending_registration_id=registration_id,
                purpose="registration_email",
                consumed_at=None
            ).one()
            challenge.expires_at = utc_now() - timedelta(seconds=1)
            db.session.commit()
        expired = self.verify_registration(
            registration_id, "email", self.email_codes[-1]
        )
        self.assertEqual(expired.status_code, 410)

        new_pending = self.register_pending(
            f"new-{self.email}", self.random_phone("+1666")
        )
        new_id = new_pending.get_json()["registration_id"]
        for _ in range(5):
            last = self.verify_registration(new_id, "email", "000000")
        self.assertEqual(last.status_code, 400)
        exhausted = self.verify_registration(new_id, "email", "111111")
        self.assertEqual(exhausted.status_code, 410)
        with app.app_context():
            challenge = AuthChallenge.query.filter_by(
                pending_registration_id=new_id,
                purpose="registration_email"
            ).one()
            self.assertEqual(challenge.attempts, 5)
            self.assertIsNotNone(challenge.consumed_at)

    def test_provider_delivery_failure_does_not_claim_otp_was_sent(self):
        with patch(
            "backend.auth.otp.send_sms_otp",
            side_effect=DeliveryError("SMS delivery failed.")
        ):
            response = self.register_pending()
        self.assertEqual(response.status_code, 503)
        self.assertIn("registration_id", response.get_json())
        self.assertNotIn("sent", response.get_json()["message"].lower())

    def test_login_requires_mfa_then_returns_jwt_and_me_accepts_it(self):
        self.finish_registration()
        login = self.client.post(
            "/api/auth/login",
            json={"email": self.email, "password": STRONG_PASSWORD}
        )
        self.assertEqual(login.status_code, 202)
        self.assertTrue(login.get_json()["mfa_required"])
        self.assertNotIn("access_token", login.get_json())

        invalid = self.client.post(
            "/api/auth/login/mfa/verify",
            json={"challenge_id": login.get_json()["challenge_id"], "code": "000000"}
        )
        self.assertEqual(invalid.status_code, 400)
        verified = self.client.post(
            "/api/auth/login/mfa/verify",
            json={
                "challenge_id": login.get_json()["challenge_id"],
                "code": self.email_codes[-1]
            }
        )
        self.assertEqual(verified.status_code, 200)
        body = verified.get_json()
        self.token_ids.append(body["session_id"])
        me = self.client.get(
            "/api/auth/me",
            headers={"Authorization": f"Bearer {body['access_token']}"}
        )
        self.assertEqual(me.status_code, 200)
        self.assertEqual(me.get_json()["user"]["email"], self.email)

    def test_wrong_password_and_unverified_legacy_login_are_rejected(self):
        self.finish_registration()
        incorrect = self.client.post(
            "/api/auth/login",
            json={"email": self.email, "password": "WrongPassword42!"}
        )
        self.assertEqual(incorrect.status_code, 401)

        legacy_email = f"legacy-{uuid.uuid4().hex}@example.test"
        with app.app_context():
            user = User(
                name="Legacy User",
                email=legacy_email,
                password_hash=generate_password_hash(STRONG_PASSWORD)
            )
            db.session.add(user)
            db.session.commit()
            self.user_ids.append(user.id)
        blocked = self.client.post(
            "/api/auth/login",
            json={"email": legacy_email, "password": STRONG_PASSWORD}
        )
        self.assertEqual(blocked.status_code, 403)
        self.assertEqual(blocked.get_json()["code"], "contact_verification_required")

    def test_legacy_accounts_must_verify_email_and_enrolled_phone(self):
        legacy_email = f"legacy-{uuid.uuid4().hex}@example.test"
        legacy_phone = self.random_phone("+1777")
        with app.app_context():
            user = User(
                name="Legacy User",
                email=legacy_email,
                password_hash=generate_password_hash(STRONG_PASSWORD)
            )
            db.session.add(user)
            db.session.commit()
            self.user_ids.append(user.id)

        started = self.client.post(
            "/api/auth/account/verify-contact/start",
            json={
                "email": legacy_email,
                "password": STRONG_PASSWORD,
                "phone_number": legacy_phone
            }
        )
        self.assertEqual(started.status_code, 202)
        email_verified = self.client.post(
            "/api/auth/account/verify-contact",
            json={
                "email": legacy_email,
                "password": STRONG_PASSWORD,
                "channel": "email",
                "code": self.email_codes[-1]
            }
        )
        self.assertEqual(email_verified.status_code, 200)
        self.assertFalse(email_verified.get_json()["account_ready"])
        phone_verified = self.client.post(
            "/api/auth/account/verify-contact",
            json={
                "email": legacy_email,
                "password": STRONG_PASSWORD,
                "channel": "sms",
                "code": self.sms_codes[-1]
            }
        )
        self.assertTrue(phone_verified.get_json()["account_ready"])

    def test_expired_and_malformed_tokens_are_rejected(self):
        self.finish_registration()
        with app.app_context():
            token = create_access_token(
                identity=str(self.user_ids[-1]),
                expires_delta=timedelta(seconds=-1)
            )
        expired = self.client.get(
            "/api/auth/me",
            headers={"Authorization": f"Bearer {token}"}
        )
        malformed = self.client.get(
            "/api/auth/me",
            headers={"Authorization": "Bearer not-a-jwt"}
        )
        missing = self.client.get("/api/auth/me")
        self.assertEqual(expired.status_code, 401)
        self.assertEqual(malformed.status_code, 401)
        self.assertEqual(missing.status_code, 401)

    def test_logout_revokes_token_and_session_list_is_user_scoped(self):
        self.finish_registration()
        token = self.finish_email_mfa()
        headers = {"Authorization": f"Bearer {token}"}
        sessions = self.client.get("/api/auth/sessions", headers=headers)
        self.assertEqual(sessions.status_code, 200)
        self.assertEqual(len(sessions.get_json()["sessions"]), 1)
        self.assertTrue(sessions.get_json()["sessions"][0]["is_current"])

        logout = self.client.post("/api/auth/logout", headers=headers)
        self.assertEqual(logout.status_code, 200)
        self.assertEqual(self.client.get("/api/auth/me", headers=headers).status_code, 401)

        with app.app_context():
            self.assertIsNotNone(db.session.get(TokenBlocklist, self.token_ids[-1]))

    def test_logout_all_revokes_every_session(self):
        self.finish_registration()
        token = self.finish_email_mfa()
        headers = {"Authorization": f"Bearer {token}"}
        result = self.client.post("/api/auth/logout-all", headers=headers)
        self.assertEqual(result.status_code, 200)
        self.assertEqual(self.client.get("/api/auth/me", headers=headers).status_code, 401)
        with app.app_context():
            session = db.session.get(AuthSession, self.token_ids[-1])
            self.assertIsNotNone(session.revoked_at)

    def test_authenticated_contact_changes_require_otp_and_notify_old_contacts(self):
        existing_email = f"registered-{uuid.uuid4().hex}@example.test"
        self.finish_registration(
            email=existing_email,
            phone=self.random_phone("+1999")
        )
        self.finish_registration()
        token = self.finish_email_mfa()
        headers = {"Authorization": f"Bearer {token}"}
        new_email = f"updated-{uuid.uuid4().hex}@example.test"

        duplicate = self.client.post(
            "/api/auth/account/contact-change",
            headers=headers,
            json={
                "contact_type": "email",
                "new_value": existing_email,
                "password": STRONG_PASSWORD
            }
        )
        self.assertEqual(duplicate.status_code, 409)

        started = self.client.post(
            "/api/auth/account/contact-change",
            headers=headers,
            json={
                "contact_type": "email",
                "new_value": new_email,
                "password": STRONG_PASSWORD
            }
        )
        self.assertEqual(started.status_code, 202, started.get_json())
        change_id = started.get_json()["contact_change_id"]
        self.assertNotIn(self.email_codes[-1], started.get_data(as_text=True))
        with app.app_context():
            self.assertEqual(User.query.filter_by(email=self.email).count(), 1)
            self.assertEqual(User.query.filter_by(email=new_email).count(), 0)

        wrong_code = "000000" if self.email_codes[-1] != "000000" else "000001"
        rejected = self.client.post(
            "/api/auth/account/contact-change/verify",
            headers=headers,
            json={"contact_change_id": change_id, "code": wrong_code}
        )
        self.assertEqual(rejected.status_code, 400)
        immediate_resend = self.client.post(
            "/api/auth/account/contact-change/resend",
            headers=headers,
            json={"contact_change_id": change_id}
        )
        self.assertEqual(immediate_resend.status_code, 429)

        with app.app_context():
            change = db.session.get(ContactChangeRequest, change_id)
            challenge = db.session.get(AuthChallenge, change.challenge_id)
            challenge.resend_after = utc_now() - timedelta(seconds=1)
            db.session.commit()
        resent = self.client.post(
            "/api/auth/account/contact-change/resend",
            headers=headers,
            json={"contact_change_id": change_id}
        )
        self.assertEqual(resent.status_code, 200, resent.get_json())
        verified = self.client.post(
            "/api/auth/account/contact-change/verify",
            headers=headers,
            json={"contact_change_id": change_id, "code": self.email_codes[-1]}
        )
        self.assertEqual(verified.status_code, 200, verified.get_json())
        self.assertEqual(verified.get_json()["contact_type"], "email")
        with app.app_context():
            user = db.session.get(User, self.user_ids[-1])
            profile = db.session.get(AccountSecurity, user.id)
            self.assertEqual(user.email, new_email)
            self.assertTrue(profile.email_verified)
        self.assertTrue(any(
            channel == "email" and recipient == self.email
            for channel, recipient, _ in self.notifications
        ))
        self.assertTrue(any(
            channel == "sms" and recipient == self.phone
            for channel, recipient, _ in self.notifications
        ))

        new_phone = self.random_phone("+1888")
        phone_start = self.client.post(
            "/api/auth/account/contact-change",
            headers=headers,
            json={
                "contact_type": "phone",
                "new_value": new_phone,
                "password": STRONG_PASSWORD
            }
        )
        self.assertEqual(phone_start.status_code, 202, phone_start.get_json())
        phone_verified = self.client.post(
            "/api/auth/account/contact-change/verify",
            headers=headers,
            json={
                "contact_change_id": phone_start.get_json()["contact_change_id"],
                "code": self.sms_codes[-1]
            }
        )
        self.assertEqual(phone_verified.status_code, 200, phone_verified.get_json())
        with app.app_context():
            profile = db.session.get(AccountSecurity, self.user_ids[-1])
            self.assertEqual(profile.phone_e164, new_phone)
            self.assertTrue(profile.phone_verified)

    def test_new_device_sessions_are_labeled_and_alerted_once_per_device(self):
        self.finish_registration()
        self.finish_email_mfa(device_name="Google Pixel 9")
        with app.app_context():
            session = AuthSession.query.filter_by(user_id=self.user_ids[-1]).one()
            self.assertEqual(session.device_name, "Google Pixel 9")
            event = SecurityEvent.query.filter_by(
                user_id=self.user_ids[-1],
                event_type="new_device_login"
            ).one()
            self.assertEqual(event.details, "Google Pixel 9")
        self.assertEqual(
            {(channel, recipient) for channel, recipient, _ in self.notifications},
            {("email", self.email), ("sms", self.phone)}
        )

        self.finish_email_mfa(device_name="Google Pixel 9", channel="sms")
        self.assertEqual(len(self.notifications), 2)

    def test_password_change_rejects_reuse_of_existing_passwords(self):
        self.finish_registration()
        token = self.finish_email_mfa()
        headers = {"Authorization": f"Bearer {token}"}
        changed = self.client.post(
            "/api/auth/password/change",
            headers=headers,
            json={
                "current_password": STRONG_PASSWORD,
                "new_password": "NewStrongPassword42!"
            }
        )
        self.assertEqual(changed.status_code, 200, changed.get_json())
        password_alerts = [
            (channel, recipient)
            for channel, recipient, message in self.notifications
            if "password was changed" in message
        ]
        self.assertEqual(
            set(password_alerts),
            {("email", self.email), ("sms", self.phone)}
        )
        reused = self.client.post(
            "/api/auth/password/change",
            headers=headers,
            json={
                "current_password": "NewStrongPassword42!",
                "new_password": STRONG_PASSWORD
            }
        )
        self.assertEqual(reused.status_code, 400)

    def test_totp_setup_and_login_mfa(self):
        self.finish_registration()
        token = self.finish_email_mfa()
        os.environ["CYBERSOS_TOTP_ENCRYPTION_KEY"] = Fernet.generate_key().decode("ascii")
        headers = {"Authorization": f"Bearer {token}"}
        setup = self.client.post(
            "/api/auth/mfa/totp/setup",
            headers=headers,
            json={"password": STRONG_PASSWORD}
        )
        self.assertEqual(setup.status_code, 200)
        totp = pyotp.parse_uri(setup.get_json()["provisioning_uri"])
        setup_code = totp.now()
        verified = self.client.post(
            "/api/auth/mfa/totp/verify",
            headers=headers,
            json={
                "challenge_id": setup.get_json()["challenge_id"],
                "code": setup_code
            }
        )
        self.assertEqual(verified.status_code, 200)

        login = self.client.post(
            "/api/auth/login",
            json={"email": self.email, "password": STRONG_PASSWORD}
        )
        self.assertEqual(login.status_code, 202)
        self.assertEqual(login.get_json()["channel"], "totp")
        current_counter = totp.timecode(utc_now())
        valid_codes = {
            totp.at((current_counter + offset) * totp.interval)
            for offset in range(-1, 2)
        }
        invalid_code = next(
            totp.at((current_counter + offset) * totp.interval)
            for offset in range(5, 25)
            if totp.at((current_counter + offset) * totp.interval) not in valid_codes
        )
        mfa = self.client.post(
            "/api/auth/login/mfa/verify",
            json={
                "challenge_id": login.get_json()["challenge_id"],
                "code": invalid_code
            }
        )
        self.assertEqual(mfa.status_code, 400)
        current_counter = totp.timecode(utc_now())
        valid_code = next(
            totp.at((current_counter + offset) * totp.interval)
            for offset in (1, 0, -1)
            if totp.at((current_counter + offset) * totp.interval) != setup_code
        )
        mfa = self.client.post(
            "/api/auth/login/mfa/verify",
            json={
                "challenge_id": login.get_json()["challenge_id"],
                "code": valid_code
            }
        )
        self.assertEqual(mfa.status_code, 200)
        self.token_ids.append(mfa.get_json()["session_id"])

    def test_password_reset_revokes_sessions_and_uses_email_otp(self):
        self.finish_registration()
        token = self.finish_email_mfa()
        request = self.client.post(
            "/api/auth/password/reset/request",
            json={"email": self.email}
        )
        self.assertEqual(request.status_code, 200)
        reset = self.client.post(
            "/api/auth/password/reset/complete",
            json={
                "email": self.email,
                "code": self.email_codes[-1],
                "new_password": "NewStrongPassword42!"
            }
        )
        self.assertEqual(reset.status_code, 200)
        self.assertEqual(
            self.client.get(
                "/api/auth/me",
                headers={"Authorization": f"Bearer {token}"}
            ).status_code,
            401
        )

    def test_recovery_code_is_single_use_as_login_mfa(self):
        self.finish_registration()
        token = self.finish_email_mfa()
        codes_response = self.client.post(
            "/api/auth/recovery-codes",
            headers={"Authorization": f"Bearer {token}"},
            json={"password": STRONG_PASSWORD}
        )
        self.assertEqual(codes_response.status_code, 201)
        code = codes_response.get_json()["recovery_codes"][0]

        first_challenge = self.client.post(
            "/api/auth/login",
            json={
                "email": self.email,
                "password": STRONG_PASSWORD,
                "channel": "recovery"
            }
        )
        first = self.client.post(
            "/api/auth/login/mfa/verify",
            json={
                "challenge_id": first_challenge.get_json()["challenge_id"],
                "code": code
            }
        )
        self.assertEqual(first.status_code, 200)
        self.token_ids.append(first.get_json()["session_id"])

        second_challenge = self.client.post(
            "/api/auth/login",
            json={
                "email": self.email,
                "password": STRONG_PASSWORD,
                "channel": "recovery"
            }
        )
        reused = self.client.post(
            "/api/auth/login/mfa/verify",
            json={
                "challenge_id": second_challenge.get_json()["challenge_id"],
                "code": code
            }
        )
        self.assertEqual(reused.status_code, 400)

    def test_passkey_options_require_configuration_and_challenges_are_one_time(self):
        self.finish_registration()
        token = self.finish_email_mfa()
        headers = {"Authorization": f"Bearer {token}"}
        with patch.dict(os.environ, {
            "CYBERSOS_WEBAUTHN_RP_ID": "example.test",
            "CYBERSOS_WEBAUTHN_ORIGINS": "android:apk-key-hash:test"
        }):
            login_options = self.client.post("/api/auth/passkeys/login/options")
            self.assertEqual(login_options.status_code, 200, login_options.get_json())
            self.assertIn("challenge", login_options.get_json()["public_key"])
            login_challenge = login_options.get_json()["challenge_id"]
            self.passkey_challenge_ids.append(login_challenge)
            invalid_login = self.client.post(
                "/api/auth/passkeys/login/complete",
                json={
                    "challenge_id": login_challenge,
                    "credential": {"id": "unknown-credential", "response": {}}
                }
            )
            self.assertEqual(invalid_login.status_code, 401)
            replay = self.client.post(
                "/api/auth/passkeys/login/complete",
                json={
                    "challenge_id": login_challenge,
                    "credential": {"id": "unknown-credential", "response": {}}
                }
            )
            self.assertEqual(replay.status_code, 410)

            registration_options = self.client.post(
                "/api/auth/passkeys/register/options",
                headers=headers,
                json={"password": STRONG_PASSWORD}
            )
            self.assertEqual(registration_options.status_code, 200)
            self.assertIn("pubKeyCredParams", registration_options.get_json()["public_key"])
            registration_challenge = registration_options.get_json()["challenge_id"]
            self.passkey_challenge_ids.append(registration_challenge)
            invalid_registration = self.client.post(
                "/api/auth/passkeys/register/complete",
                headers=headers,
                json={
                    "challenge_id": registration_challenge,
                    "credential": {"id": "not-a-credential", "response": {}}
                }
            )
            self.assertEqual(invalid_registration.status_code, 400)


if __name__ == "__main__":
    unittest.main()
