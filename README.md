# CyberSOS 360

## Authentication API

The backend exposes JSON authentication endpoints under `/api/auth`. User
passwords are stored only as Werkzeug hashes, and the SQLite database is
created at `backend/instance/cybersos.sqlite3`. Access tokens expire after 30
minutes; `POST /logout` revokes the presented token.

| Method | Endpoint | Purpose |
| --- | --- | --- |
| POST | `/api/auth/register` | Register with `name`, `email`, and `password` |
| POST | `/api/auth/login` | Authenticate with `email` and `password`; returns `access_token` and public user data |
| GET | `/api/auth/me` | Return public user data for the bearer token |
| POST | `/api/auth/logout` | Revoke the bearer token |

Send the token on protected requests as
`Authorization: Bearer <access_token>`. Registration returns HTTP 201, duplicate
email returns 409, invalid input returns 400, invalid credentials return 401,
and protected requests without a valid token return 401. User responses never
include password hashes.

Set a stable, random `JWT_SECRET_KEY` of at least 32 characters before starting
the server. Development generates a temporary key if it is absent; tokens
become invalid after a restart. Production mode (`CYBERSOS_ENV=production`)
refuses to start without the key. Keep it outside source control and serve
production traffic over HTTPS.

```powershell
$env:JWT_SECRET_KEY = "<random secret of at least 32 characters>"
.\venv\Scripts\python.exe backend\app.py
```

This checkout contains no Android Gradle project, Kotlin screens, or existing
Retrofit/network layer, so Android screens have not been modified. In the
separate Android project, connect its existing login and registration actions
to the endpoints above, use an OkHttp interceptor to attach the bearer token,
and persist that token in Android Keystore-backed encrypted storage. The
Android emulator can reach a host development server using `10.0.2.2` as the
host address; use HTTPS in production.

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

## Multilingual scam candidate (review only)

The optional multilingual candidate workflow does not modify the current Flask
models or API. From the repository root in PowerShell, using the backend
virtual environment:

```powershell
.\backend\venv\Scripts\python.exe -m pip install -r requirements.txt
.\backend\venv\Scripts\python.exe ml\prepare_multilingual_seed.py
.\backend\venv\Scripts\python.exe ml\train_multilingual_candidate.py
.\backend\venv\Scripts\python.exe ml\evaluate_multilingual_candidate.py
```

The preparation scans existing CSV, Excel, and Arrow data files, so install
the root ML requirements into this environment before running the workflow.

Preparation reads `datasets/raw/cybersos_multilingual_seed.csv` as UTF-8,
normalizes language metadata without changing message scripts, and writes the
prepared data, ambiguous-label review rows, and audit to
`datasets/processed/multilingual_v2`. Only explicit `safe` and `scam` labels
are accepted; `spam` and `ham` are not mapped. Synthetic provenance and
scenario groups are retained. The candidate workflow trains on text only,
compares word, character, and combined TF-IDF Logistic Regression pipelines,
and selects a threshold and feature variant on a group-disjoint validation
partition. General-spam class 1 is excluded rather than treated as scam.

The candidate pipelines and selected artifact are saved under
`ml/models/multilingual_v2`; the evaluation report, predictions, and
misclassified examples are saved under `reports/multilingual_v2`. In this
checkout, the legacy test split is diagnostic only: all six source-level group
IDs also occur in development, three normalized test messages overlap
development, and test `data_type` is `unspecified`. There is no verified,
independent real-message test set available. Synthetic examples are never
reported as real-world test performance.

After review, `candidate.joblib` can be loaded as a complete text-input
pipeline, but it is binary (Legitimate / Scam-Fraud), not a drop-in replacement
for the current three-class endpoint, which also distinguishes General Spam.
Do not switch the Flask route until that category behavior is explicitly
decided and tested. Keep the existing model/vectorizer paths unchanged during
review; rollback for a future gated integration is to restore the current
three-class model and vectorizer paths in `backend/app.py`.

### Read-only independent evaluation

After placing `datasets/evaluation/independent_messages.csv`, run this from the
repository root in PowerShell:

```powershell
.\backend\venv\Scripts\python.exe ml\evaluate_independent_multilingual.py
```

The CSV requires `text`, `label`, and `language`; `scenario_id` is preserved
when present. By default, only exact `safe`/`legitimate` and
`scam`/`scam/fraud` labels are mapped. Other labels, including `spam` and
`ham`, are excluded and reported, not converted. For different explicit labels
or column names, use `--safe-label`, `--scam-label`, `--text-column`, and
`--label-column` (for example, `--safe-label 0 --scam-label 2` only when those
values have that documented meaning).

This evaluator loads the existing fitted vectorizer and model, uses the
experimental classifier's class-2 decision and the candidate threshold from
`ml/models/multilingual_v2/manifest.json`, and never retrains or tunes on the
test file. It writes the report, predictions, errors, and excluded rows to
`reports/multilingual_v2/independent_evaluation`; it does not modify datasets
or model artifacts. It requires pandas, scikit-learn, and joblib; it does not
require Flask, pyarrow, or openpyxl. If the test CSV is absent, it stops with
an explicit file-not-found error.

## Marathi spam/ham classifier (experimental)

The separate `POST /api/predict-marathi` endpoint uses the fitted
`ml_practice/saved_models/sms_advanced_pipeline_v3.joblib` pipeline. It combines
NFC Unicode normalization, word TF-IDF (unigrams/bigrams), character TF-IDF
(3–6 character n-grams), and `LinearSVC`. The pipeline contains its fitted
vectorizers; there is no separate vectorizer artifact. The endpoint loads and
caches the pipeline on first use. Configure another artifact with
`CYBERSOS_MARATHI_MODEL_PATH`.

The model returns only `HAM` or `SPAM`. These are dataset labels, not
`LEGITIMATE` and `SCAM`; spam can be unwanted advertising, and a ham result
does not establish safety. The SVM score is not a calibrated probability, so
the API deliberately does not return a confidence value. It has no model
explanations, so `reasons` is empty rather than fabricated. Its risk display is
`MEDIUM` for SPAM and `LOW` for HAM, with an explicit safety disclaimer.

### Data and evaluation

The v3 training set at `ml_practice/data/marathi_sms_advanced_v3.csv` has
1,944 synthetic/template-generated Marathi examples: 1,296 train, 324
validation, and 324 test. The grouped split keeps category/template families
apart; the audit records no exact duplicates and no group overlap between
partitions. Each partition includes Devanagari, Romanized, and mixed
Marathi-English samples. The test set has 108 messages per script and 162 HAM
and 162 SPAM labels. Its test results were previously inspected for an earlier
candidate, so this is diagnostic evidence, not a completely blind final test.

On that 324-message test, v3 reported accuracy **86.7%**, SPAM precision
**82.5%**, recall **93.2%**, F1 **87.5%**, and confusion matrix
`[[130, 32], [11, 151]]` (HAM row first). The corresponding false-positive
and false-negative rates are **19.8%** and **6.8%**. By script, SPAM
precision/recall/F1 were: Devanagari **83.6% / 94.4% / 88.7%** (108 rows),
mixed **84.1% / 98.1% / 90.6%** (108), and Roman **79.7% / 87.0% / 83.2%**
(108). All of these messages are synthetic.

The candidates were also compared on the same 200-row
`datasets/evaluation/marathi_sms_holdout.csv`. These are additional
diagnostic-only results; this synthetic holdout was previously evaluated for
v2 and contains no SPAM examples among its 23 pure-Devanagari messages, so
Devanagari recall/F1 cannot be measured there.

| Candidate | Accuracy | SPAM precision | SPAM recall | SPAM F1 | FPR / FNR | FP / FN |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| advanced_v2 | 97.0% | 96.1% | 98.0% | 97.0% | 4.0% / 2.0% | 4 / 2 |
| advanced_v3 | 94.5% | 96.8% | 92.0% | 94.4% | 3.0% / 8.0% | 3 / 8 |
| marathi_v3_1 | 73.5% | 73.3% | 74.0% | 73.6% | 27.0% / 26.0% | 27 / 26 |
| marathi_v3 | 63.5% | 59.4% | 85.0% | 70.0% | 58.0% / 15.0% | 58 / 15 |

`advanced_v3` is the provisional endpoint model because its separately
reported grouped test has balanced coverage of all three scripts and, on that
same test, slightly higher F1 and recall than v2 (v2: F1 86.2%, recall 87.0%).
The shared 200-row diagnostic instead favors v2. Together with synthetic
generation, prior inspection, and the empty positive Devanagari subgroup,
these results are not sufficient to establish a reliable production winner
or real-world accuracy. More independently collected and human-reviewed
Marathi messages are required.

The Marathi source data and evaluation artifacts are under `datasets/marathi`,
`datasets/raw/marathi_sms_*`, `datasets/evaluation/marathi_sms_holdout.csv`,
and `ml_practice/data`. Reports are in
`reports/marathi_sms_advanced_v3` and `reports/marathi_v3_1`.

To intentionally regenerate the data and retrain from the repository root in
PowerShell (both scripts protect existing outputs unless `--overwrite` is
provided):

```powershell
.\backend\venv\Scripts\python.exe ml_practice\generate_advanced_v3.py
.\backend\venv\Scripts\python.exe ml_practice\train_advanced_v3.py
```

Only add `--overwrite` when you intend to replace the generated v3 data,
model, and reports.

### API

Request:

```json
{"message":"तुमचे बँक खाते बंद होणार आहे. लगेच लिंक उघडा."}
```

The following is the actual response captured from the checked-in model:

```json
{
  "success": true,
  "language": "Marathi",
  "prediction": "SPAM",
  "classification_type": "binary_spam_detection",
  "risk_level": "MEDIUM",
  "reasons": [],
  "recommended_action": "Treat this as potentially unwanted. Do not follow links or share OTPs or banking details; verify requests through an official channel.",
  "model_name": "marathi_advanced_v3",
  "message": "The experimental Marathi model classified this message as SPAM. Spam is not confirmation of fraud.",
  "received_text": "तुमचे बँक खाते बंद होणार आहे. लगेच लिंक उघडा."
}
```

Invalid input returns HTTP 400; a missing/incompatible model returns 503; an
inference error returns 500. Romanized and mixed-script text are accepted by
the model, but the available evidence for those scripts is synthetic only.
There is no automatic language detector: the Android user explicitly chooses
Marathi analysis, avoiding a guess based on script alone.

## URL phishing detection

The Flask backend exposes `POST /api/analyze-url/`. It accepts a JSON object
with a `url` string containing an absolute HTTP or HTTPS URL of at most 2,048
characters:

```json
{"url":"https://example.com/login"}
```

The endpoint validates the input, then loads and caches the checked-in
candidate pipeline at
`ml/models/url_detection/url_phishing_pipeline_candidate.joblib`. Set
`CYBERSOS_URL_MODEL_PATH` to use another compatible fitted pipeline. The
classifier processes URL text only; it does not open the URL, make DNS or
network requests, or follow redirects. Model scores are uncalibrated, and a
legitimate prediction is not a safety guarantee. Model-load or inference
failures return HTTP 503 without exposing internal details.

Example response (the class and score depend on the model):

```json
{
  "success": true,
  "url": "https://example.com/login",
  "predicted_class": "phishing",
  "model_score": 0.92,
  "warning": "Potential phishing URL detected. Do not open it or enter credentials.",
  "disclaimer": "This model detects phishing patterns, not every malicious URL. A legitimate prediction does not guarantee safety."
}
```

From the repository root in PowerShell, use the existing backend environment
to run a local prediction and the focused API tests:

```powershell
.\backend\venv\Scripts\python.exe -m ml.url_detection.predict "https://example.com/login"
.\backend\venv\Scripts\python.exe -m unittest discover -s backend -p "test_url_classifier_api.py"
```

The earlier URL training notes describe a CSV with `url` and `type` columns
and `legitimate` / `phishing` labels. This checkout contains neither the
training/evaluation scripts nor that source dataset, so URL training and
held-out evaluation cannot currently be reproduced. The checked-in model is a
candidate artifact; its output is not evidence of independently validated
real-world performance.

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
