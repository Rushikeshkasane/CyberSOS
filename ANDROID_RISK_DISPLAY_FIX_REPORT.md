# Android Risk Display Fix Report

## 1. Root Cause

A repeatable display defect could not be reproduced in the current source:

- `MainActivity` calls `analyzeHybrid` for English messages.
- `AnalysisApi.analyzeHybrid` calls exactly `/api/analyze-hybrid`.
- `AnalysisResponseParser.parse` reads the explicit `risk_level` field and validates that it is `LOW`, `MEDIUM`, or `HIGH`.
- `showAnalysis` renders `analysis.riskLevel` directly.
- Direct backend testing returned `LOW` for the appointment and `HIGH` for both scam examples.

The evidence indicates that the previously observed legitimate-message HIGH display was likely caused by stale or mismatched runtime code, rather than a current parser mapping from `prediction` to `riskLevel`. The exact old APK/UI state could not be recovered for a forensic comparison.

## 2. Responsible Code Before Hardening

The English submission path in [MainActivity.kt](/C:/Users/Rushikesh%20Kasane/CyberSOS/android-frontend/app/src/main/java/com/example/cybersos/MainActivity.kt) was already calling `analyzeHybrid`. The parser in [AnalysisApi.kt](/C:/Users/Rushikesh%20Kasane/CyberSOS/android-frontend/app/src/main/java/com/example/cybersos/AnalysisApi.kt) had explicit risk parsing but lacked:

- stale-response invalidation
- hybrid HTTP status metadata
- secondary prediction/spam/status metadata
- explicit non-sensitive request/response diagnostic logs

## 3. Why a Legitimate Message Could Display HIGH

No current code path derives final risk from any non-empty reason or secondary SMS score. However, stale APK state or an older response could have been displayed because requests did not have an invalidation token, and UI state was not guaranteed to ignore a response that arrived after a later input/reset.

## 4. Files Modified

- [MainActivity.kt](/C:/Users/Rushikesh%20Kasane/CyberSOS/android-frontend/app/src/main/java/com/example/cybersos/MainActivity.kt)
- [AnalysisApi.kt](/C:/Users/Rushikesh%20Kasane/CyberSOS/android-frontend/app/src/main/java/com/example/cybersos/AnalysisApi.kt)
- [AnalysisApiTest.kt](/C:/Users/Rushikesh%20Kasane/CyberSOS/android-frontend/app/src/test/java/com/example/cybersos/AnalysisApiTest.kt)

Backend model behavior was not modified.

Timestamped source backups were created under:

- `.backups/risk-display-20270101-212633/`

## 5. Fix Implemented

- Added a monotonically increasing request ID for English and Marathi analysis requests.
- Added stale-response rejection in the UI thread.
- Invalidated pending UI responses when message text changes or Clear is used.
- Preserved HTTP 200 status in `AnalysisResult` for diagnostics.
- Mapped hybrid `secondary_prediction`, `secondary_spam_score`, and `secondary_status`.
- Added explicit status/risk/prediction diagnostic logging without message contents.
- Required valid `LOW`, `MEDIUM`, or `HIGH` risk values.
- Kept the backend `risk_level` authoritative; secondary SMS disagreement cannot overwrite it.

## 6. Tests Added

- Hybrid endpoint path and request JSON.
- Hybrid prediction/model metadata mapping.
- Legitimate response maps to LOW.
- General Spam response maps to MEDIUM.
- Missing `risk_level` throws a parsing error.
- Secondary SMS disagreement preserves LOW.
- Existing HTTP failure, malformed response, Marathi, QR, and URL tests remain.

## 7. Test Results

- Android unit tests: passed.
- Relevant backend tests: 13 passed.
- Clean Android debug build: passed.
- Direct Flask three-message check:
  - Appointment: `Legitimate`, `LOW`
  - Bank KYC: `Scam / Fraud`, `HIGH`
  - Fake iPhone prize: `Scam / Fraud`, `HIGH`

## 8. Build and APK

- Build: `gradlew clean assembleDebug -PCYBERSOS_API_BASE_URL=http://10.0.2.2:5000`
- APK: `android-frontend/app/build/outputs/apk/debug/app-debug.apk`
- Size: 31,184,762 bytes
- Timestamp: 2027-01-01 21:29:36
- SHA-256: `E4641C5BE360B1ED2AD8A462AD77892993483EDC21134A683EC835EE23997660`
- Generated `BuildConfig.API_BASE_URL`: `http://10.0.2.2:5000`

## 9. Emulator Installation

- Emulator: `emulator-5554`
- Package: `com.example.cybersos`
- Installation: successful using `adb install -r`
- Version: `1.0`
- Version code: `1`

## 10. Actual Android Test Results

Verified through the emulator:

- Appointment message: Android displayed `LOW RISK`, `Prediction: Legitimate`, and the matching low-risk recommendation.
- Diagnostic log confirmed HTTP 200, `prediction=Legitimate`, `risk=LOW`, and successful parsing.

The bank and prize emulator UI interactions could not be completed reliably through automated coordinate input, so they are not claimed as verified Android UI results.

## 11. Remaining Limitations

- No automated emulator text-entry harness is included in the current test suite.
- Exact bank and prize UI submissions require manual verification or a UI automation framework.
- The previous runtime root cause could not be proven without the earlier APK/state.
