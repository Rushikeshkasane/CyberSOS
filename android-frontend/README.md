# CyberSOS 360

CyberSOS 360 is an Android message checker backed by a Flask
rule-based baseline. It is not a trained machine-learning system, and a
LOW-risk result is not a guarantee that a message is safe.

## Start the Flask backend

From the project root, install the dependency once:

```powershell
python -m pip install -r requirements.txt
```

Then start Flask with this PowerShell command:

```powershell
python -m flask --app backend.app run --host=0.0.0.0 --port=5000
```

The Android message analyzer sends `POST /api/analyze-sms/` with
`{"message":"..."}`. QR analysis sends `POST /api/qr/analyze`; authentication
uses the routes described below. The URL Scanner and Evidence Vault currently
perform their scans and storage locally on-device and do not call backend
endpoints.

The debug build uses one generated `BuildConfig.API_BASE_URL` for every
backend-connected feature. The checked-in default,
`http://10.0.2.2:5000/`, is for the Android emulator only. For a physical
Android device, build with the development computer's current LAN IPv4 address:

```powershell
.\gradlew.bat :app:assembleDebug -PCYBERSOS_API_BASE_URL=http://192.168.1.20:5000/
```

Replace the example address with the computer's actual LAN IP (find it with
`ipconfig`). The phone and computer must be on a network that permits device-to-
device connections. Flask must listen on `0.0.0.0`, and the computer firewall
must allow inbound port 5000. For Android Studio's Run button, set
`CYBERSOS_API_BASE_URL` in the project's `gradle.properties`, then sync Gradle
and run the `app` configuration. Command-line `-P` overrides that property.
For an emulator, use `http://10.0.2.2:5000/`. Cleartext HTTP is permitted only by
the debug manifest; release builds retain Android's default cleartext
restriction and should use HTTPS.

Login and registration use `POST /api/auth/login` and
`POST /api/auth/register`. A successful login token is encrypted with an
AES-GCM key held by Android Keystore and checked with `GET /api/auth/me` when
the login activity starts. Logout is available from the QR Scanner Settings
and URL Scanner Settings screens; it calls `POST /api/auth/logout` and clears
the local token. The Retrofit authorization interceptor sends the bearer token
for protected authentication requests. Authentication uses the same generated
backend URL. The reusable `BackendApi.checkHealth()` performs `GET /api/health`
on an IO dispatcher.

The app rejects blank messages and messages longer than 5,000 characters before
sending them to `POST /api/analyze-sms/`.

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
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

For a physical Android device using ADB reverse forwarding, configure
CYBERSOS_API_BASE_URL as http://127.0.0.1:5000/ and run:

```powershell
adb reverse tcp:5000 tcp:5000
adb reverse --list
```
