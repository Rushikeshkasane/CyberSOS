# CYBERTRINETRA 360 Hybrid Integration Report

## 1. Original Problems

- English Android analysis called `/analyze` instead of the hybrid endpoint.
- The Android parser did not map hybrid prediction metadata.
- The Gradle default backend URL used localhost, which does not reach host Flask from the emulator.
- The hybrid response and Android contract needed focused automated coverage.

## 2. Root Causes

- Partial hybrid implementation was present in the Flask backend and `AnalysisApi`, but `MainActivity` was not using `analyzeHybrid`.
- `AnalysisResponseParser.parse` omitted `prediction`, `classification_type`, and `model_name`.
- `app/build.gradle.kts` defaulted `API_BASE_URL` to `http://127.0.0.1:5000`.
- Secondary model output had not been separated from primary risk classification consistently.

## 3. Files Modified

- `backend/app.py`
- `backend/test_app.py`
- `android-frontend/app/src/main/java/com/example/cybersos/MainActivity.kt`
- `android-frontend/app/src/main/java/com/example/cybersos/AnalysisApi.kt`
- `android-frontend/app/src/test/java/com/example/cybersos/AnalysisApiTest.kt`
- `android-frontend/app/build.gradle.kts`
- `android-frontend/scripts/build-install-emulator.ps1`
- `HYBRID_INTEGRATION_REPORT.md`

## 4. Backend Architecture

The English hybrid endpoint uses the three-class model as primary classification, the portable SMS model as a secondary signal, and explicit English rule indicators for explainable escalation.

The secondary SMS result cannot raise risk to HIGH by itself. Missing secondary model output retains the primary and rule-based assessment.

The primary model failure returns HTTP 503. The endpoint supports JSON validation and 5000-character message limits.

## 5. Android Integration

- English messages call `api.analyzeHybrid`.
- Marathi messages continue to call `/api/predict-marathi`.
- QR and URL methods remain unchanged.
- Hybrid prediction metadata is mapped into `AnalysisResult` without fabricating missing values.

## 6. APK Procedure

Run:

```powershell
.\android-frontend\scripts\build-install-emulator.ps1
```

Or manually:

```powershell
cd .\android-frontend
.\gradlew.bat assembleDebug "-PCYBERSOS_API_BASE_URL=http://10.0.2.2:5000"
$adb="$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb -s emulator-5554 install -r .\app\build\outputs\apk\debug\app-debug.apk
& $adb -s emulator-5554 shell pm list packages com.example.cybersos
```

## 7. Verification Results

### Backend

- Flask backend health endpoint returned HTTP 200.
- The existing and new backend API test modules passed: 13 tests.
- Full backend discovery ran 83 tests; 74 passed and 9 existing authentication expectations failed because `/register` and `/login` intentionally return HTTP 404.
- Android unit tests passed with Gradle `testDebugUnitTest`.
- The latest debug APK built successfully.

### Android

- Emulator: `emulator-5554`
- Package: `com.example.cybersos`
- Version: `1.0` (`versionCode=1`)
- APK exists at `android-frontend/app/build/outputs/apk/debug/app-debug.apk`.
- APK size: 31,341,301 bytes.
- APK SHA-256: `330C943429AA1E7BDE05A410709DD7FA8079EDC28B8761964B5594476D8C9301`
- In-place install completed successfully.
- The app launcher activity opened successfully on the emulator.

### ML Evaluation

Existing three-class test evaluation results:

- Accuracy: 95.85%
- Legitimate: precision 98%, recall 97%, F1 97%
- General Spam: precision 92%, recall 95%, F1 94%
- Scam / Fraud: precision 94%, recall 92%, F1 93%
- Confusion matrix: `[[5011,158,22],[100,2320,13],[3,44,531]]`

These metrics are from the existing split test partition and should not be represented as independent unseen-data results until separately validated. English, Marathi, Hinglish, and Devanagari are not claimed as equally verified.

## 8. Known Limitations

- Authentication routes remain intentionally unimplemented.
- Hybrid model scores are classifier outputs, not verified real-world fraud probabilities.
- Marathi and multilingual support require independent language-specific evaluation.
- Emulator UI interaction beyond launch requires manual verification.

## 9. Remaining Manual Verification

1. Start Flask on the host with `python -m backend.app`.
2. Open the installed app on `emulator-5554`.
3. Submit English, Marathi, QR, and URL examples.
4. Confirm hybrid English output and preserved Marathi/QR/URL behavior.
