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

The Android app sends `POST /analyze` with `{"message":"..."}`. Successful
responses contain `status`, `risk_level`, `message`, `reasons`,
`recommended_action`, and `received_text`. Empty or malformed requests receive
HTTP 400.

The default Android emulator URL is `http://10.0.2.2:5000`. For a physical
device, set `CYBERSOS_API_BASE_URL` to the development computer's LAN address
when building, for example:

```powershell
.\gradlew.bat assembleDebug -PCYBERSOS_API_BASE_URL=http://192.168.1.10:5000
```

The development computer's firewall must allow inbound port 5000. The Flask
server must listen on `0.0.0.0` for LAN access; the command above does so.
Cleartext HTTP is enabled only in debug builds. Configure an HTTPS URL for
release builds.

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
