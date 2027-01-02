param(
    [string]$AdbPath = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe",
    [string]$EmulatorId = "emulator-5554",
    [string]$ApiBaseUrl = "http://10.0.2.2:5000"
)

$ErrorActionPreference = "Stop"
$androidRoot = Split-Path -Parent $PSScriptRoot
$apk = Join-Path $androidRoot "app\build\outputs\apk\debug\app-debug.apk"

Push-Location $androidRoot
try {
    & .\gradlew.bat assembleDebug "-PCYBERSOS_API_BASE_URL=$ApiBaseUrl"
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle debug build failed."
    }
} finally {
    Pop-Location
}

if (-not (Test-Path $adbPath)) {
    throw "ADB was not found at $adbPath"
}
if (-not (Test-Path $apk)) {
    throw "Debug APK was not generated at $apk"
}

$device = & $adbPath -s $EmulatorId get-state
if ($LASTEXITCODE -ne 0 -or $device -ne "device") {
    throw "Emulator $EmulatorId is not ready."
}

& $adbPath -s $EmulatorId install -r $apk
if ($LASTEXITCODE -ne 0) {
    throw "APK installation failed."
}

$package = "com.example.cybersos"
& $adbPath -s $EmulatorId shell pm path $package
& $adbPath -s $EmulatorId shell dumpsys package $package |
    Select-String "versionName|versionCode"

$file = Get-Item $apk
"APK=$($file.FullName)"
"SizeBytes=$($file.Length)"
"Timestamp=$($file.LastWriteTime)"
"SHA256=$((Get-FileHash $apk -Algorithm SHA256).Hash)"
