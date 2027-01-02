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

The Flask API accepts `POST /analyze` with a JSON object containing a
`message` string. It returns the existing assessment fields:
`status`, `analysis_status`, `risk_level`, `message`, `reasons`,
`recommended_action`, and `received_text`, plus optional `analysis_source`
(`ml`, `rules`, or `hybrid`).

The backend loads `ml/models/sms_spam_model.joblib` once when
`backend/app.py` is imported. It expects a fitted scikit-learn model with
`predict`, `predict_proba`, and classes `0` (ham) and `1` (spam). The model
result is labeled `ML prediction (experimental)`. Matching configured rule
indicators are returned separately in `reasons`; the source is then `hybrid`.
The display mapping is:

- `HIGH`: spam predicted with at least 75% model confidence, or two or more
  rule indicators match.
- `MEDIUM`: uncertain model prediction, or one rule indicator matches.
- `LOW`: ham predicted with at least 75% model confidence and no rule indicator.

The confidence comes from `predict_proba`; it is not a calibrated probability
that a message is safe or fraudulent. `LOW` is never a guarantee of safety.
If the artifact is missing or inference fails, the API returns a clearly
labeled English-keyword rule fallback (`analysis_source: rules`). The checked-in
backend currently has no multilingual rule implementation. This classifier is
for SMS spam/ham only, not a comprehensive fraud detector.

## Data and training

The raw training dataset is not included in this repository. A suitable
starting source is the [UCI SMS Spam Collection](https://archive.ics.uci.edu/dataset/228/sms+spam+collection)
(5,574 English SMS messages; UCI license: [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)).
Please attribute Almeida and Hidalgo (2011), UCI Machine Learning Repository,
DOI [10.24432/C5CC84](https://doi.org/10.24432/C5CC84).

Download the UCI archive and place its `SMSSpamCollection` file at
`datasets/raw/SMSSpamCollection`. Each row must be tab-separated: `ham` or
`spam`, then the message. These are spam/ham labels; spam can include
promotions and nuisance messages and is not equivalent to confirmed fraud.
The data is English; no Hindi or Marathi training/evaluation is claimed.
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
models or API. From the repository root in PowerShell, using the existing ML
environment:

```powershell
.\.venv-ml\Scripts\python.exe ml\prepare_multilingual_seed.py
.\.venv-ml\Scripts\python.exe ml\train_multilingual_candidate.py
.\.venv-ml\Scripts\python.exe ml\evaluate_multilingual_candidate.py
```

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

## URL phishing detection

The URL phishing workflow is separate from the SMS and multilingual models.
The Flask backend exposes `POST /api/analyze-url/`; this endpoint reads URL
text only and never opens or visits a submitted URL. It requires a JSON object
with a `url` string containing an absolute HTTP or HTTPS URL (up to 2,048
characters). The input training CSV requires `url` and `type` columns with
`legitimate` and `phishing` labels.

Using the existing `.venv-ml` environment from the repository root:

```powershell
.\.venv-ml\Scripts\python.exe -m ml.url_detection.train
.\.venv-ml\Scripts\python.exe -m unittest ml.url_detection.test_url_detection
.\.venv-ml\Scripts\python.exe -m ml.url_detection.predict "https://example.com/login"
```

Training validates labels, removes unusable/conflicting rows and duplicate
URLs, then uses stratified hostname-grouped splits so one hostname cannot
appear across training, model-selection, and held-out test partitions. URL
feature extraction and character TF-IDF are fitted only inside each training
pipeline. Candidate selection uses validation macro F1 (then phishing recall
and phishing F1 as tie-breakers); the held-out test partition is evaluated
only after selection. Metrics and the per-class report are written to
`reports/url_detection/evaluation.json`; the complete fitted pipeline is saved
to `ml/models/url_detection/url_phishing_pipeline.joblib`.

The URL endpoint returns the submitted `url`, `predicted_class`,
`model_score`, and `warning`, plus a disclaimer that the model detects phishing
patterns and may miss other malicious URLs. Model scores are uncalibrated, and
a legitimate prediction is not a safety guarantee. The URL pipeline is cached
after its first valid request and reused for later requests; a model-load or
inference failure returns HTTP 503 without exposing internal details.

Request body:

```json
{"url": "https://example.com/login"}
```

Example response (the label and score depend on the model):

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

Start the Flask backend from the repository root with the existing ML
environment:

```powershell
.\.venv-ml\Scripts\python.exe backend\app.py
```

Submit a URL from PowerShell:

```powershell
Invoke-RestMethod -Uri http://127.0.0.1:5000/api/analyze-url/ -Method Post -ContentType 'application/json' -Body '{"url":"https://example.com/login"}'
```

Run the URL model, URL API, and existing SMS API tests:

```powershell
.\.venv-ml\Scripts\python.exe -m unittest ml.url_detection.test_url_detection
.\.venv-ml\Scripts\python.exe -m unittest discover -s backend -p "test_url_classifier_api.py"
.\.venv-ml\Scripts\python.exe -m unittest discover -s backend -p "test_sms_classifier_api.py"
```

### Read-only independent evaluation

After placing `datasets/evaluation/independent_messages.csv`, run this from the
repository root in PowerShell:

```powershell
.\.venv-ml\Scripts\python.exe ml\evaluate_independent_multilingual.py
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
or model artifacts. The current `.venv-ml` has the required pandas,
scikit-learn, and joblib packages; Flask, pyarrow, and openpyxl are not
required by this evaluator. If the test CSV is absent, it stops with an
explicit file-not-found error.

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

For Android verification, use the backend address already configured in the
Android app. Submit a safe-looking message and a scam-like message, and compare
the returned `received_text`, `analysis_status`, and `risk_level` with the
assessment card. This checkout does not contain Android Gradle or manifest
files, so Android endpoint configuration, JSON parsing, builds, and device
tests must be checked in the separate Android project.
