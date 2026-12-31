# CyberSOS 360

## SMS classifier

The Android message analyzer sends `POST /analyze`; it uses
`backend/models/sms_portable.json` and a small set of English rule indicators.
`POST /api/predict-sms` uses the same portable model. The score is not a
calibrated probability that a message is safe or fraudulent, and `LOW` is not
a guarantee of safety.

`POST /api/analyze-sms/` is a separate experimental spam/ham endpoint. It
loads `ml_practice/saved_models/sms_advanced_pipeline_v2.joblib` lazily and
caches the fitted pipeline. The Marathi endpoint documented below uses its own
v3 artifact; neither changes the existing three-class `/api/predict-scam`
route.

## QR payload analysis API

The Android client can send locally decoded QR content to
`POST http://<backend-host>:5000/api/qr/analyze` as JSON:

```json
{
  "payload": "https://example.com",
  "payload_type": "URL"
}
```

`payload` must be a non-empty string of at most 5,000 Unicode characters.
`payload_type` is `URL`, `UPI`, `TEXT`, or `OTHER` (case-insensitive). The
server independently classifies the payload structure and does not trust a
mismatched client type. `URL` means an HTTP(S) URL or domain-like URL;
`UPI` means a `upi:` URI; `TEXT` means ordinary readable text; `OTHER` means
an unsupported URI scheme or non-text/control payload.

A successful response uses this shape:

```json
{
  "success": true,
  "payload_type": "URL",
  "risk_level": "HIGH",
  "risk_score": 50,
  "findings": [
    {
      "code": "IP_BASED_URL",
      "severity": "HIGH",
      "description": "URL uses an IP address instead of a normal domain."
    }
  ],
  "explanation": "The listed heuristic indicators contributed to this risk score. They are not proof of fraud.",
  "recommended_action": "Do not act on this content. Verify independently using a trusted channel.",
  "fraud_verdict": "not_assessed",
  "safety": {
    "url_opened": false,
    "payment_initiated": false,
    "payload_executed": false
  }
}
```

The response above corresponds to
`{"payload":"https://192.0.2.1/login","payload_type":"URL"}`.

Risk score is the sum of documented rule points, capped at 100; it is not a
probability. URL rules assign points for HTTP-only transport (15), malformed
or missing hostname (35???40), IP host (50), shortener (20), lookalike signals
(20), suspicious encoding (15), redirect-like parameters (15), userinfo (30),
and nonstandard port (5). UPI rules assign points for malformed structure or
payee (35???40), duplicate/unknown parameters (10???15), suspicious notes (20),
malformed amount/currency (15), and an embedded external URL (20). Text rules
assign points for payment requests (15), credential requests (35), urgency
(15), possible impersonation combinations (15), and embedded URL indicators
(10 plus applicable static URL findings). Recognized Wi-Fi configuration,
contact/message/location, vCard/MECARD/MATMSG, and common payment URI formats
are informational and add 0 points; Wi-Fi data is not returned in the
response. Explicitly executable or privileged schemes (`javascript`, `data`,
`file`, `intent`) add 50. Other unrecognized URI schemes add 20, not HIGH by
default. A client/server type mismatch adds 5. Points from distinct findings
are added and capped at 100. `LOW` is 0???19,
`MEDIUM` is 20???49, and `HIGH` is 50???100. These thresholds are heuristic
display bands, not validated fraud probabilities.

Errors return JSON with `success: false`, `error`, and `message`. Codes include
`invalid_content_type`, `invalid_json`, `invalid_payload`, `empty_payload`,
`payload_too_long`, `invalid_payload_type`, and
`internal_processing_error`. Validation errors use HTTP 400, an oversized
payload uses 413, and an unexpected processing failure uses 500 without
returning a stack trace.

Android can use Retrofit/Gson or OkHttp to POST UTF-8 `application/json`; send
the locally decoded string and local type, then parse only the response fields
above. Do not send a client-computed risk score. Render the decoded content as
inert text; do not automatically launch links, payment apps, or URI handlers.
The backend performs no DNS or external requests, follows no redirects, and
never initiates payments or executes payloads. Findings are indicators only.
`fraud_verdict` remains `not_assessed`; no real-world fraud accuracy is claimed.
The prior image-upload QR implementation described in project context is not
present in this checkout, so this API does not replace or remove an available
image route.

## Data and training

The UCI English training file is not included in this repository. A suitable
starting source is the [UCI SMS Spam Collection](https://archive.ics.uci.edu/dataset/228/sms+spam+collection)
(5,574 English SMS messages; UCI license: [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)).
Please attribute Almeida and Hidalgo (2011), UCI Machine Learning Repository,
DOI [10.24432/C5CC84](https://doi.org/10.24432/C5CC84).

Download the UCI archive and place its `SMSSpamCollection` file at
`datasets/raw/SMSSpamCollection`. Each row must be tab-separated: `ham` or
`spam`, then the message. These are spam/ham labels; spam can include
promotions and nuisance messages and is not equivalent to confirmed fraud.
This UCI workflow is English-only. Separate experimental Marathi datasets and
their limitations are documented below.
Dataset files are git-ignored.

From the repository root in PowerShell, using the backend virtual environment:

```powershell
.\backend\venv\Scripts\python.exe -m pip install -r backend\requirements.txt
.\backend\venv\Scripts\python.exe ml\prepare_dataset.py
.\backend\venv\Scripts\python.exe ml\train_model.py
```

Training removes normalized exact duplicate messages before splitting and
excludes identical messages with conflicting labels. It uses a stratified
held-out split and fits TF-IDF only inside the training pipeline. The script
prints precision, recall, F1, and the confusion matrix, then saves the complete
fitted pipeline to `ml/models/sms_spam_model.joblib`. Training is separate
from API inference. Restart Flask after training so it loads the new artifact.
The saved artifact cannot be loaded in the current Windows environment because
Application Control blocks a scikit-learn native DLL; resolving that policy
failure is required before the trained model can serve predictions here.

## Run and verify the backend

```powershell
.\backend\venv\Scripts\python.exe backend\app.py
```

The development server remains on `127.0.0.1:5000`. Test the current API from
PowerShell:

```powershell
Invoke-RestMethod -Uri http://127.0.0.1:5000/analyze -Method Post -ContentType 'application/json' -Body '{"message":"Your account is blocked. Send your OTP to claim your prize now."}'
```

Run the backend tests with:

```powershell
.\backend\venv\Scripts\python.exe -m unittest discover -s backend -p "test_*.py"
.\backend\venv\Scripts\python.exe ml\test_model.py
```

Run the focused QR API tests with:

```powershell
.\backend\venv\Scripts\python.exe -m unittest discover -s backend -p "test_qr_payload_api.py"
```

Send a sample request from PowerShell with:

```powershell
Invoke-RestMethod -Uri http://127.0.0.1:5000/api/qr/analyze -Method Post -ContentType 'application/json; charset=utf-8' -Body '{"payload":"https://192.0.2.1/login","payload_type":"URL"}'
```

The Android project is in `android-frontend`. The existing “Analyze Message”
button continues to use `/analyze`; “Analyze as Marathi (experimental)” uses
`/api/predict-marathi`. The client reuses `AnalysisApi` and
`BuildConfig.API_BASE_URL`. Set the Gradle property
`CYBERSOS_API_BASE_URL` when the default emulator URL is not appropriate, for
example:

```powershell
cd android-frontend
.\gradlew.bat -PCYBERSOS_API_BASE_URL=http://<backend-host>:5000 :app:assembleDebug
```

Run Android unit tests and build the debug APK with:

```powershell
cd android-frontend
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

This checkout was built with a complete JDK 25 installation. A JRE without
`jlink` is not sufficient for the Android build. No emulator/device test was
run as part of this integration.
