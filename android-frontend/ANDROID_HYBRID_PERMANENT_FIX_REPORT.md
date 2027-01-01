# Android Hybrid Analyzer Fix Report

## Summary

The Android Studio debug build was reading the wrong Gradle property name, and the English Message Analyzer called the legacy SMS endpoint. Both are corrected in source. The final debug APK was installed on `emulator-5554`; it used the emulator URL, posted all three requested examples to `/api/analyze-hybrid`, received HTTP 200 responses, and displayed LOW, HIGH, and HIGH risk respectively.

The IDE debugger integration did not permit a post-fix Android Studio Run/Debug launch (`Android App: app` had no runner). Therefore the APK-level runtime verification below is **not** claimed as post-fix Android Studio Run/Debug verification.

## Root Causes and Configuration

- `app/build.gradle.kts` previously called `gradleProperty` with a URL as the property name. It therefore ignored `CYBERSOS_API_BASE_URL` in `gradle.properties` and used its fallback. The fallback happened to produce `http://10.0.2.2:5000/` for the debug build, masking the property lookup error.
- The English Message Analyzer called `AnalysisApi.analyze()`, which posted to `/api/analyze-sms/`. In the pre-fix Android Studio Debug session, the appointment/preset analysis entered this method and returned HTTP 200 from that legacy endpoint.
- The repository's manually built `installed-emulator.apk` was not the same binary as the debug APK installed before this fix, despite having the same package and version. The manual APK's SHA-256 was `9A94A86C6C7D218474B5B165C528A1CF08906C316CACD72F920EF4C6EF40E812` and its embedded base URL was `http://10.15.57.183:5000/`. The pre-fix installed APK hash was `4CD53830BE46CB6E2B93C042BB9875F128EE1846F9872525ECD0F4FC789C7EE2` and its embedded URL was `http://10.0.2.2:5000/`.
- The Android Studio `app` configuration selects module `CyberSOS.app`. There are no product flavors, application ID suffixes, or duplicate `MainActivity`, `MessageAnalyzerActivity`, or `AnalysisApi` source-set implementations. The verified debug variant uses application ID `com.example.cybersos`, version name `1.0`, and version code `1`.

The Gradle script now reads `CYBERSOS_API_BASE_URL` directly for debug, whose project default is `http://10.0.2.2:5000/`. Release uses the separate `CYBERSOS_PRODUCTION_API_BASE_URL` property and release packaging fails if it is not configured. Android Studio and command-line debug builds therefore resolve the same project property, with `-P` available to override it.

## Runtime Flow and Response Handling

`MainActivity` opens `MessageAnalyzerActivity`; the Analyze button now calls `AnalysisApi.analyzeHybrid`, which posts exactly to `/api/analyze-hybrid`. The legacy `/api/analyze-sms/` method remains available and is still covered by its dedicated test; QR and URL analysis paths were not changed.

The parser maps `prediction` and `risk_level` independently, rejects missing/invalid risk levels, and displays the backend `risk_level` as authoritative. It also maps hybrid metadata and secondary score fields without allowing secondary values to change the final risk. Each request gets a UUID, is sent in `X-Request-ID`, and is associated with its response and UI update. Starting a request clears the prior result, disables duplicate submissions, and outdated responses are ignored; failures display an error instead of a fabricated prediction.

Debug-only Android diagnostics include application ID, variant, base URL, endpoint, request ID, HTTP status, parsed prediction/risk, and exception type. They do not include message contents. Flask source now logs the request ID, method, path, and status and echoes valid request IDs in `X-Request-ID`, without changing prediction logic.

## Files Modified

- `app/build.gradle.kts`
- `gradle.properties`
- `app/src/main/java/com/example/cybersos/AnalysisApi.kt`
- `app/src/main/java/com/example/cybersos/MessageAnalyzerActivity.kt`
- `app/src/test/java/com/example/cybersos/AnalysisApiTest.kt`
- `app/src/test/java/com/example/cybersos/BackendApiTest.kt`
- `../backend/app.py`
- `../backend/test_app.py`

Snapshots of the original source files are in the session backup directory outside the repository.

## Verification

| Check | Result |
|---|---|
| `.\gradlew.bat clean :app:assembleDebug "-PCYBERSOS_API_BASE_URL=http://10.0.2.2:5000/"` | Passed |
| `.\gradlew.bat :app:testDebugUnitTest "-PCYBERSOS_API_BASE_URL=http://10.0.2.2:5000/"` | Passed |
| Flask backend unit tests (`backend.test_app`, `backend.test_sms_classifier_api`, `backend.test_url_classifier_api`) | Passed, 30 tests |
| Generated debug BuildConfig | `APPLICATION_ID=com.example.cybersos`, `BUILD_TYPE=debug`, `VERSION_NAME=1.0`, `VERSION_CODE=1`, `API_BASE_URL=http://10.0.2.2:5000/` |
| Final APK installation on `emulator-5554` | Passed; installed APK SHA-256 matched build output: `C746182679CB1AD55CC9CD1956C11A63A9F56E486F9B864199EFAA1A8E1EF5AE` |
| Appointment through installed Android debug APK | `POST http://10.0.2.2:5000/api/analyze-hybrid`, HTTP 200, parsed `Legitimate / LOW`, displayed `LOW RISK` |
| Bank KYC scam through installed Android debug APK | Same endpoint, HTTP 200, parsed `Scam / Fraud / HIGH`, displayed `HIGH RISK` |
| Fake prize through installed Android debug APK | Same endpoint, HTTP 200, parsed `Scam / Fraud / HIGH`, displayed `HIGH RISK` |
| Direct requests to the live service on `127.0.0.1:5000` with the three supplied examples | All returned HTTP 200 with the expected prediction and risk fields |
| Legacy SMS, QR, and URL regression tests | Passed in the Android unit-test suite |
| Request-ID middleware test | Passed in the Flask unit-test suite |

## Android Studio Run/Debug Status and Limitations

Before the source fix, the IDE Debug session confirmed the incorrect `/api/analyze-sms/` call. After the fix, the debugger tool reported that the existing `app` Android App configuration was “not runnable: there are no runners for Android App: app.” The final installed debug APK was exercised directly on the emulator, but post-fix Android Studio Run-button and Debug-button launches are **not verified**.

The active Flask service returned the correct hybrid predictions to Android but did not echo `X-Request-ID`; the debug client logs this explicitly and still associates the valid response with the initiating Android request. Also, the checked-out `backend/app.py` has no `/api/analyze-hybrid` route, even though the service currently answering on port 5000 does. Its `/api/health` behavior also differs from the checked-out implementation. The active service is therefore not verified as running this checkout's Flask source. No hybrid prediction route or model logic was invented or changed. Deploy/restart the intended Flask source with its hybrid route and request-ID middleware, then rerun the post-fix Android Studio Run and Debug checks to complete the remaining acceptance criteria.
