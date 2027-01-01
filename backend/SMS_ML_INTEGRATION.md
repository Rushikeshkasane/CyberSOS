# Marathi SMS model API (Flask)

This repository contains an existing Flask backend (`backend/app.py`), not a
Django project. The advanced Marathi spam/ham pipeline is exposed through that
backend without replacing its existing routes.

## Endpoint

`POST /api/analyze-sms/` accepts `application/json`:

```json
{"message": "तुमचे बँक खाते बंद होणार आहे. लगेच OTP पाठवा."}
```

The response contains `success`, `prediction`, `status`, `risk_level`,
`user_message`, `recommendation`, `model_version`, and `disclaimer`. No
confidence score is returned. `risk_level` is a direct mapping of the model's
spam/ham label, not a calibrated risk estimate. A ham result does not guarantee
safety, and a spam result does not confirm fraud.

Invalid JSON/input returns JSON with HTTP 400, an unsupported method returns
JSON with HTTP 405, and a missing or incompatible model returns a generic JSON
HTTP 503. SMS text is neither logged by this route nor returned in its response.

## Model and configuration

The complete pipeline is loaded lazily and cached per Flask worker from
`ml_practice/saved_models/sms_advanced_pipeline_v2.joblib`. Override the path
with the `CYBERSOS_SMS_MODEL_PATH` environment variable or the Flask app config
key of the same name. Relative paths are resolved from the repository root.
Only trusted local joblib artifacts should be loaded.

The serving environment used here has Flask 3.1.3, joblib 1.6.0,
scikit-learn 1.10.0, NumPy 2.5.5, and SciPy 1.18.1; the saved pipeline loads
and predicts in `.venv-ml`. Existing `backend/requirements.txt` already
declares the needed Flask, joblib, and scikit-learn versions, so no dependency
change was needed.

## Run and test in PowerShell

From the project root:

```powershell
.\.venv-ml\Scripts\python.exe backend\app.py
```

In another PowerShell window:

```powershell
$body = @{ message = "KYC बंद होण्याआधी OTP <OTP> या link वर पाठवा <URL>." } | ConvertTo-Json -Compress
Invoke-RestMethod -Uri http://127.0.0.1:5000/api/analyze-sms/ -Method Post -ContentType 'application/json' -Body $body

$body = @{ message = "मी संध्याकाळी घरी येईन, काळजी करू नकोस." } | ConvertTo-Json -Compress
Invoke-RestMethod -Uri http://127.0.0.1:5000/api/analyze-sms/ -Method Post -ContentType 'application/json' -Body $body
```

Run backend tests with:

```powershell
.\.venv-ml\Scripts\python.exe -m unittest discover -s backend -p 'test_sms_classifier_api.py'
```

## Android integration and security

An Android client can POST the JSON body to the backend host and parse the
returned fields. Keep the model artifact on the server; do not package or serve
the joblib file to clients. Authentication is available under `/api/auth`; protected requests use
`Authorization: Bearer <access_token>`. The development server still binds to
loopback. Do not expose it publicly as-is: deployment for a remote Android
client needs HTTPS, appropriate rate limiting, and a production WSGI server.
Native Android requests do not use browser CORS enforcement. No CSRF protection
was disabled or changed.

## Limitations

The training corpus is mostly synthetic/template-generated and the 200-row
evaluation set is synthetic and has already been used for diagnostic evaluation.
Its 97% accuracy is not a per-message probability and is not evidence of
real-world performance. An earlier manual smoke-check report that this message
was labeled ham came from PowerShell corrupting Marathi characters during input;
with UTF-8 preserved, the v2 model labels it spam. Treat predictions as
experimental; verify sensitive requests through official channels.
