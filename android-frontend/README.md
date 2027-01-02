# CyberSOS 360

CyberSOS 360 is an Android message checker backed by a Flask
rule-based baseline. It is not a trained machine-learning system, and a
LOW-risk result is not a guarantee that a message is safe.

## Start the Flask backend

From the project root, install the dependency once:

```powershell
python -m pip install -r requirements.txt
```

Then start Flask on loopback with this PowerShell command:

```powershell
python -m flask --app backend.app run --host=127.0.0.1 --port=5000
```

The Android app sends `POST /analyze` with `{"message":"..."}`. Successful
responses contain `status`, `risk_level`, `message`, `reasons`,
`recommended_action`, and `received_text`. Empty or malformed requests receive
HTTP 400.

The debug build defaults to `http://127.0.0.1:5000`, which works on a physical
device when ADB reverse forwarding is active:

```powershell
adb reverse tcp:5000 tcp:5000
adb reverse --list
```

For an Android emulator, override the base URL with `http://10.0.2.2:5000`:

```powershell
.\gradlew.bat assembleDebug -PCYBERSOS_API_BASE_URL=http://10.0.2.2:5000
```

For a physical device without ADB reverse, use the development computer's LAN
address and start Flask with `--host=0.0.0.0`; allow port 5000 through the
firewall only on a trusted network. Cleartext HTTP is enabled only in debug
builds. Configure an HTTPS URL for release builds.

The backend does not currently implement `/login` or `/register`; those
requests return HTTP 404 with a JSON `endpoint_not_implemented` error. Analysis
endpoints do not require authentication.

Login and registration use `POST /api/auth/login` and
`POST /api/auth/register`. A successful login token is encrypted with an
AES-GCM key held by Android Keystore and checked with `GET /api/auth/me` when
the login activity starts. Logout is available from the QR Scanner Settings
and URL Scanner Settings screens; it calls `POST /api/auth/logout` and clears
the local token. The Retrofit authorization interceptor sends the bearer token
for protected authentication requests. Authentication uses the same configured
backend URL by default and can be configured independently with
`CYBERSOS_AUTH_API_BASE_URL` (use `http://10.0.2.2:5000/` for the Android
emulator), for example:

```powershell
.\gradlew.bat assembleDebug -PCYBERSOS_AUTH_API_BASE_URL=http://192.168.1.25:5000/
```

The app rejects blank messages and messages longer than 5,000 characters before
sending them to `POST /analyze`.

The login screen includes a local demo-user option that opens the message
analyzer without authentication. It does not create or authenticate a server
account; the Flask backend must still be running to analyze messages.

## Tests and Android build

Run backend tests:

```powershell
python -m unittest backend.test_app -v
```

Build the Android app and run its unit tests:

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```
