# Local setup and verification (Windows)

This is a local setup guide for Seeds. The desktop app, harness server,
companion sidecar, relay, and computer-use runtime are in this repository;
the Android companion is under `android/`.

The short version:

```powershell
# 1. Toolchain: Node 24+ and pnpm 10.33
node --version
pnpm --version

# 2. Dependencies
pnpm install --frozen-lockfile

# 3. Harness on 127.0.0.1:8799 (isolated data folder)
$env:OMB_DATA_DIR = "$env:LOCALAPPDATA\SeedsLocal"
$env:OMB_PORT = "8799"
$env:OMB_WEBHOOK_PORT = "8800"
$env:OMB_PUBLIC_URL = "http://127.0.0.1:8799"
pnpm dev:server

# 4. UI in a second terminal
pnpm dev

# 5. Electron shell in a third terminal
pnpm dev:desktop
```

For the Android companion:

```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
cd android
.\gradlew.bat :core:test :app:testDebugUnitTest :app:assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

See the runbook for phone pairing over USB/ADB or Wi-Fi, the QR/deep-link
format, provider configuration, and the known limitations (including the real
Claude account used here being out of credits).
