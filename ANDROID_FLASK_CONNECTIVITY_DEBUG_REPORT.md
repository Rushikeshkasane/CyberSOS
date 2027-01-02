# Android-Flask Connectivity Debug Report

## 1. Root Cause

The current Android runtime did send HTTP requests once the latest APK was installed. The observed previous symptom was not caused by local rule-based fallback or secondary-score risk calculation.

Two connectivity issues were found and fixed:

- The debug manifest previously enabled global cleartext HTTP traffic.
- The main manifest had no explicit development network security policy for the emulator host.

The implementation now uses an explicit emulator-host-only cleartext policy for `10.0.2.2` and denies cleartext by default.

The APK from the earlier verification could not be proven to match the currently running source, so stale/previous APK state remains a possible reason for the originally reported HIGH result.

## 2. Runtime URL

Generated `BuildConfig.API_BASE_URL`:

- `http://10.0.2.2:5000/`

Resolved hybrid URL:

- `http://10.0.2.2:5000/api/analyze-hybrid`

The English `submitMessage()` path calls `api.analyzeHybrid`, and `analyzeHybrid` uses `transport.post("/api/analyze-hybrid", ...)`.

## 3. Files Modified

- `android-frontend/app/src/main/AndroidManifest.xml`
- `android-frontend/app/src/debug/AndroidManifest.xml`
- `android-frontend/app/src/main/res/xml/network_security_config.xml`
- `android-frontend/app/src/main/java/com/example/cybersos/AnalysisApi.kt`
- `android-frontend/app/src/main/java/com/example/cybersos/MainActivity.kt`
- `backend/app.py`

Source backups:

- `.backups/connectivity-20270101-215747/`

## 4. Logging Added

Android Logcat now records:

- Analyze button/request submission lifecycle.
- Request ID.
- Resolved host and port.
- Endpoint path.
- HTTP status.
- Parsed prediction and risk.
- IOException and parsing failures.

No message contents or sensitive fields are logged.

Flask continues to run on `0.0.0.0:5000` with the development reloader disabled. Existing Flask middleware logs method, path, and response status.

## 5. Fallback Audit

No Android local fallback or legacy prediction implementation overwrote successful hybrid results.

The UI:

- Uses `riskLevel` only as an enum set from the backend `risk_level`.
- Rejects missing or unknown risk values.
- Does not derive final risk from secondary spam scores.
- Clears previous results on text changes and Clear.
- Ignores responses whose request ID is no longer current.
- Shows an error state for HTTP or parsing failures.

## 6. Tests

- Android unit tests: passed.
- Targeted backend tests: 13 passed.
- Clean debug build: passed.
- APK installed successfully on `emulator-5554`.

APK:

- Size: 31,185,275 bytes
- SHA-256: `8971C84E3A4F5B05959130861F1607925DD327BA7B269A7926FF0F16DF0BA7DA`

## 7. Actual Emulator Verification

Android Logcat confirmed:

- `POST /api/analyze-hybrid`
- Host `10.0.2.2`, port `5000`
- HTTP response `200`
- Parsed prediction `Legitimate`
- Parsed risk `LOW`
- Successful parser delivery

Android UI accessibility state confirmed:

- `LOW RISK`
- `Prediction: Legitimate`
- Low-risk recommended action

The successful HTTP 200 response proves the Flask endpoint served the Android request. Direct Flask testing for the exact appointment message also returned `Legitimate / LOW`.

The separate captured Flask terminal view did not print the application request lines, despite successful HTTP 200 and Android response parsing. This capture limitation does not invalidate the HTTP response evidence, but request logging should be treated as requiring a foreground terminal or file logger for future verification.

## 8. Remaining Manual Checks

- Submit the bank KYC and fake iPhone prize messages in the Android UI.
- Confirm both display `Scam / Fraud / HIGH`.
