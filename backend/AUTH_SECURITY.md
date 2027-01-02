# Authentication and account security

The authentication API is mounted at `/api/auth`. Registration and login do not issue a JWT until the required verification steps complete. Protected routes use `Authorization: Bearer <access_token>`.

## Database update

Authentication security data is stored in additive tables defined in `backend/auth/models.py`. The existing application startup calls `db.create_all()`, which creates missing tables without altering the existing `users` table. Back up the database before deploying any release; use the repository's migration process if existing columns or constraints are changed in a future release.

## Provider and security configuration

Set these variables in the backend process environment or a secret manager. Do not commit provider credentials or generated keys.

| Variable | Purpose |
| --- | --- |
| `CYBERSOS_ENV` | Set to `production` for production validation. |
| `JWT_SECRET_KEY` | At least 32 characters of random secret material; required in production. |
| `CYBERSOS_SMTP_HOST`, `CYBERSOS_SMTP_PORT`, `CYBERSOS_SMTP_USERNAME`, `CYBERSOS_SMTP_PASSWORD`, `CYBERSOS_SMTP_FROM` | SMTP/TLS email OTP delivery. |
| `CYBERSOS_TWILIO_ACCOUNT_SID`, `CYBERSOS_TWILIO_AUTH_TOKEN`, `CYBERSOS_TWILIO_FROM_NUMBER` | Twilio SMS OTP delivery. |
| `CYBERSOS_OTP_PEPPER` | Secret HMAC pepper for OTP hashes; required in production. |
| `CYBERSOS_RECOVERY_PEPPER` | Secret HMAC pepper for recovery-code hashes; required in production. |
| `CYBERSOS_TOTP_ENCRYPTION_KEY` | Fernet key used to encrypt TOTP secrets. |
| `RATELIMIT_STORAGE_URI` | Shared rate-limit store such as Redis; required in production. |
| `CYBERSOS_WEBAUTHN_RP_ID` | A real relying-party DNS domain for passkeys. |
| `CYBERSOS_WEBAUTHN_ORIGINS` | Comma-separated trusted WebAuthn origins, including the Android origin `android:apk-key-hash:<signing-certificate-sha256>` when applicable. |

Generate independent random secrets for JWT, OTP, and recovery-code use. Generate the Fernet key with `Fernet.generate_key()`. Configure HTTPS for non-development traffic. The Android development build permits cleartext only to the configured backend LAN IP; do not use that HTTP setup in production.

Passkey enrollment and use require the RP domain and Android Digital Asset Links association at `https://<RP_ID>/.well-known/assetlinks.json`, with the app package and signing-certificate fingerprint. The development LAN IP is not a suitable RP domain.

## Endpoint contracts

| Method and path | Request body | Authentication | Success |
| --- | --- | --- | --- |
| `POST /api/auth/register` | `name`, `email`, `phone_number` in E.164 format, `password` | No | `202`: `registration_id`, expiry and resend interval; sends separate email and SMS codes. |
| `POST /api/auth/register/verify` | `registration_id`, `channel` (`email` or `sms`), `code` | No | `200`: channel accepted, still pending; `201`: both contacts verified and account activated. |
| `POST /api/auth/register/resend` | `registration_id`, `channel` | No | `200`: code resent. |
| `POST /api/auth/account/verify-contact/start` | `email`, `password`, `phone_number` in E.164 format | No | `202`: contact verification codes sent for a legacy account. |
| `POST /api/auth/account/verify-contact` | `email`, `password`, `channel`, `code` | No | `200`: verification state and `account_ready`. |
| `POST /api/auth/account/contact-change` | `contact_type` (`email` or `phone`), `new_value`, current `password`, optional `totp_code` | Bearer JWT | `202`: sends a verification code to the new contact and returns `contact_change_id`, expiry and resend interval. |
| `POST /api/auth/account/contact-change/resend` | `contact_change_id` | Bearer JWT | `200`: sends a replacement code after the cooldown. |
| `POST /api/auth/account/contact-change/verify` | `contact_change_id`, six-digit `code` | Bearer JWT | `200`: updates and verifies the contact; old verified contacts receive a security alert when delivery is configured. |
| `POST /api/auth/login` | `email`, `password`, optional `channel` (`email`, `sms`, `totp`, or `recovery`) | No | `202`: `challenge_id`, selected channel and expiry; no JWT is returned. |
| `POST /api/auth/login/mfa/verify` | `challenge_id`, `code` | No | `200`: `access_token`, user and session ID after MFA. |
| `GET /api/auth/me` | — | Bearer JWT | `200`: current user. |
| `POST /api/auth/logout` | — | Bearer JWT | `200`: revoke current JWT/session. |
| `POST /api/auth/logout-all` | — | Bearer JWT | `200`: revoke every active session. |
| `GET /api/auth/security` | — | Bearer JWT | `200`: verified-contact and security-feature status. |
| `GET /api/auth/security/events` | — | Bearer JWT | `200`: latest security events. |
| `GET /api/auth/sessions` | — | Bearer JWT | `200`: active session/device metadata. |
| `DELETE /api/auth/sessions/<session_id>` | — | Bearer JWT | `200`: revoke the selected session. |
| `POST /api/auth/mfa/totp/setup` | `password` | Bearer JWT | `200`: provisioning URI and one-time setup challenge. |
| `POST /api/auth/mfa/totp/verify` | `challenge_id`, six-digit `code` | Bearer JWT | `200`: enables TOTP after first-code verification. |
| `POST /api/auth/mfa/totp/disable` | `password`, six-digit `code` | Bearer JWT | `200`: disables TOTP after reauthentication. |
| `POST /api/auth/recovery-codes` | `password`, optional `totp_code` | Bearer JWT | `201`: one-time display of new recovery codes. |
| `POST /api/auth/password/reset/request` | `email` | No | `200`: generic response to avoid account enumeration. |
| `POST /api/auth/password/reset/complete` | `email`, emailed `code`, `new_password` | No | `200`: reset succeeds and existing sessions are revoked. |
| `POST /api/auth/password/change` | `current_password`, `new_password`, optional `totp_code` | Bearer JWT | `200`: changes password and revokes other sessions. |
| `GET /api/auth/passkeys/availability` | — | No | `200`: reports whether server-side WebAuthn RP configuration is present; the Android client hides passkey actions when unavailable. |
| `POST /api/auth/passkeys/register/options` | `password` | Bearer JWT | `200`: WebAuthn creation options and challenge. |
| `POST /api/auth/passkeys/register/complete` | `challenge_id`, `credential` (Credential Manager registration JSON) | Bearer JWT | `201`: verified passkey is registered. |
| `POST /api/auth/passkeys/login/options` | — | No | `200`: WebAuthn request options and challenge. |
| `POST /api/auth/passkeys/login/complete` | `challenge_id`, `credential` (Credential Manager assertion JSON) | No | `200`: verified passkey returns a JWT and session. |
| `GET /api/auth/passkeys` | — | Bearer JWT | `200`: registered, non-revoked passkeys. |
| `DELETE /api/auth/passkeys/<credential_id>` | — | Bearer JWT | `200`: revokes the selected passkey. |

Invalid input returns a JSON object containing `success: false` and a user-facing `message`; OTP attempt/expiry failures, throttling, duplicate contacts, invalid credentials, and provider/configuration failures use appropriate non-2xx statuses. OTPs and secret hashes are never included in API responses.

Android authentication API requests include the privacy-limited `X-Device-Name` header (manufacturer and model, capped at 100 characters). The value is stored with the session and included in a `new_device_login` security event. A first-seen device, password or MFA changes, recovery-code regeneration, and passkey enrollment or revocation trigger alerts to verified contacts; verified contact changes notify the old email and phone. Delivery uses the SMTP and Twilio configuration above. Provider delivery failures are logged without logging contact contents or OTPs and do not undo a successful contact change or login.

## Development setup

The Android auth client reads `CYBERSOS_AUTH_API_BASE_URL` through Gradle `BuildConfig`. `android-frontend/gradle.properties` currently points it at the development backend laptop. Change that property for another environment; the unrelated scanning API base URL remains independent.
