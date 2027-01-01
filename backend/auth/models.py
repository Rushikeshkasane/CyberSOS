
from datetime import datetime, timezone

from werkzeug.security import generate_password_hash, check_password_hash

from backend.extensions import db


def utc_now():
    return datetime.now(timezone.utc)


def utc_expired(value, now=None):
    now = now or utc_now()
    if value.tzinfo is None:
        value = value.replace(tzinfo=timezone.utc)
    return value <= now


class User(db.Model):

    __tablename__ = "users"

    id = db.Column(db.Integer, primary_key=True)

    name = db.Column(
        db.String(100),
        nullable=False
    )

    email = db.Column(
        db.String(255),
        unique=True,
        nullable=False,
        index=True
    )

    password_hash = db.Column(
        db.String(255),
        nullable=False
    )

    created_at = db.Column(
        db.DateTime(timezone=True),
        default=utc_now,
        nullable=False
    )

    def set_password(self, password):
        self.password_hash = generate_password_hash(password)

    def check_password(self, password):
        return check_password_hash(
            self.password_hash,
            password
        )

    def to_dict(self):
        return {
            "id": self.id,
            "name": self.name,
            "email": self.email,
            "created_at": self.created_at.isoformat()
        }


class TokenBlocklist(db.Model):

    __tablename__ = "token_blocklist"

    jti = db.Column(db.String(36), primary_key=True)

    revoked_at = db.Column(
        db.DateTime(timezone=True),
        default=utc_now,
        nullable=False
    )


class AccountSecurity(db.Model):
    __tablename__ = "account_security"

    user_id = db.Column(
        db.Integer,
        db.ForeignKey("users.id", ondelete="CASCADE"),
        primary_key=True
    )
    phone_e164 = db.Column(db.String(16), unique=True, nullable=True)
    email_verified = db.Column(db.Boolean, nullable=False, default=False)
    phone_verified = db.Column(db.Boolean, nullable=False, default=False)
    totp_secret_encrypted = db.Column(db.LargeBinary, nullable=True)
    totp_pending_secret_encrypted = db.Column(db.LargeBinary, nullable=True)
    totp_enabled = db.Column(db.Boolean, nullable=False, default=False)
    failed_login_attempts = db.Column(db.Integer, nullable=False, default=0)
    locked_until = db.Column(db.DateTime(timezone=True), nullable=True)
    created_at = db.Column(db.DateTime(timezone=True), nullable=False, default=utc_now)
    updated_at = db.Column(
        db.DateTime(timezone=True),
        nullable=False,
        default=utc_now,
        onupdate=utc_now
    )


class PendingRegistration(db.Model):
    __tablename__ = "pending_registrations"

    id = db.Column(db.String(36), primary_key=True)
    name = db.Column(db.String(100), nullable=False)
    email = db.Column(db.String(255), nullable=False, unique=True, index=True)
    phone_e164 = db.Column(db.String(16), nullable=False, unique=True, index=True)
    password_hash = db.Column(db.String(255), nullable=False)
    email_verified = db.Column(db.Boolean, nullable=False, default=False)
    phone_verified = db.Column(db.Boolean, nullable=False, default=False)
    created_at = db.Column(db.DateTime(timezone=True), nullable=False, default=utc_now)
    expires_at = db.Column(db.DateTime(timezone=True), nullable=False)


class ContactChangeRequest(db.Model):
    __tablename__ = "auth_contact_change_requests"
    __table_args__ = (
        db.UniqueConstraint(
            "contact_type",
            "target",
            name="uq_auth_contact_change_target"
        ),
    )

    id = db.Column(db.String(36), primary_key=True)
    user_id = db.Column(
        db.Integer,
        db.ForeignKey("users.id", ondelete="CASCADE"),
        nullable=False,
        index=True
    )
    contact_type = db.Column(db.String(8), nullable=False)
    target = db.Column(db.String(255), nullable=False)
    challenge_id = db.Column(
        db.String(36),
        db.ForeignKey("auth_challenges.id"),
        nullable=False,
        unique=True
    )
    created_at = db.Column(db.DateTime(timezone=True), nullable=False, default=utc_now)
    expires_at = db.Column(db.DateTime(timezone=True), nullable=False)


class AuthChallenge(db.Model):
    __tablename__ = "auth_challenges"

    id = db.Column(db.String(36), primary_key=True)
    purpose = db.Column(db.String(32), nullable=False, index=True)
    channel = db.Column(db.String(16), nullable=False)
    user_id = db.Column(db.Integer, db.ForeignKey("users.id", ondelete="CASCADE"))
    pending_registration_id = db.Column(
        db.String(36),
        db.ForeignKey("pending_registrations.id", ondelete="CASCADE")
    )
    code_hash = db.Column(db.String(64), nullable=True)
    created_at = db.Column(db.DateTime(timezone=True), nullable=False, default=utc_now)
    expires_at = db.Column(db.DateTime(timezone=True), nullable=False)
    resend_after = db.Column(db.DateTime(timezone=True), nullable=False)
    attempts = db.Column(db.Integer, nullable=False, default=0)
    consumed_at = db.Column(db.DateTime(timezone=True), nullable=True)


class AuthSession(db.Model):
    __tablename__ = "auth_sessions"

    jti = db.Column(db.String(36), primary_key=True)
    user_id = db.Column(
        db.Integer,
        db.ForeignKey("users.id", ondelete="CASCADE"),
        nullable=False,
        index=True
    )
    device_name = db.Column(db.String(100), nullable=False, default="Android device")
    created_at = db.Column(db.DateTime(timezone=True), nullable=False, default=utc_now)
    last_seen_at = db.Column(db.DateTime(timezone=True), nullable=False, default=utc_now)
    revoked_at = db.Column(db.DateTime(timezone=True), nullable=True)


class RecoveryCode(db.Model):
    __tablename__ = "auth_recovery_codes"

    id = db.Column(db.Integer, primary_key=True)
    user_id = db.Column(
        db.Integer,
        db.ForeignKey("users.id", ondelete="CASCADE"),
        nullable=False,
        index=True
    )
    code_hash = db.Column(db.String(64), nullable=False, unique=True)
    created_at = db.Column(db.DateTime(timezone=True), nullable=False, default=utc_now)
    used_at = db.Column(db.DateTime(timezone=True), nullable=True)


class TotpReplay(db.Model):
    __tablename__ = "auth_totp_replays"

    user_id = db.Column(
        db.Integer,
        db.ForeignKey("users.id", ondelete="CASCADE"),
        primary_key=True
    )
    secret_hash = db.Column(db.String(64), primary_key=True)
    counter = db.Column(db.Integer, primary_key=True)
    used_at = db.Column(db.DateTime(timezone=True), nullable=False, default=utc_now)


class PasswordHistory(db.Model):
    __tablename__ = "auth_password_history"

    id = db.Column(db.Integer, primary_key=True)
    user_id = db.Column(
        db.Integer,
        db.ForeignKey("users.id", ondelete="CASCADE"),
        nullable=False,
        index=True
    )
    password_hash = db.Column(db.String(255), nullable=False)
    created_at = db.Column(db.DateTime(timezone=True), nullable=False, default=utc_now)


class PasskeyCredential(db.Model):
    __tablename__ = "auth_passkey_credentials"

    credential_id = db.Column(db.String(1024), primary_key=True)
    user_id = db.Column(
        db.Integer,
        db.ForeignKey("users.id", ondelete="CASCADE"),
        nullable=False,
        index=True
    )
    public_key = db.Column(db.LargeBinary, nullable=False)
    sign_count = db.Column(db.Integer, nullable=False, default=0)
    name = db.Column(db.String(100), nullable=False, default="Passkey")
    created_at = db.Column(db.DateTime(timezone=True), nullable=False, default=utc_now)
    revoked_at = db.Column(db.DateTime(timezone=True), nullable=True)


class PasskeyChallenge(db.Model):
    __tablename__ = "auth_passkey_challenges"

    id = db.Column(db.String(36), primary_key=True)
    user_id = db.Column(db.Integer, db.ForeignKey("users.id", ondelete="CASCADE"))
    purpose = db.Column(db.String(16), nullable=False)
    state_json = db.Column(db.Text, nullable=False)
    created_at = db.Column(db.DateTime(timezone=True), nullable=False, default=utc_now)
    expires_at = db.Column(db.DateTime(timezone=True), nullable=False)
    consumed_at = db.Column(db.DateTime(timezone=True), nullable=True)


class SecurityEvent(db.Model):
    __tablename__ = "auth_security_events"

    id = db.Column(db.Integer, primary_key=True)
    user_id = db.Column(db.Integer, db.ForeignKey("users.id", ondelete="SET NULL"), index=True)
    event_type = db.Column(db.String(64), nullable=False, index=True)
    remote_address_hash = db.Column(db.String(64), nullable=True)
    details = db.Column(db.String(255), nullable=True)
    created_at = db.Column(db.DateTime(timezone=True), nullable=False, default=utc_now)
