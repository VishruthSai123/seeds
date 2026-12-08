# Seeds local runbook

This is the practical guide for running the full Seeds stack from this
checkout: harness server, desktop renderer and Electron shell, Android
companion, pairing, and end-to-end agent turns.

It is written for the verification setup used here (Windows 11 x64, Node 24,
JDK 17, Android SDK 37, a USB-connected Android phone). Commands for macOS and
Ubuntu are the upstream commands in the repository README.

## 1. What is in this checkout

| Part | Path | Notes |
| --- | --- | --- |
| Desktop renderer | `src/`, `index.html`, `vite.config.ts` | React + Vite, Electron Chromium |
| Electron shell | `electron/` | `electron/boot.mjs` → `electron/main.mjs` |
| Harness server | `server/` | `server/index.ts`, CLI in `server/cli.ts` |
| Engine drivers | `server/drivers/` | Claude, Codex, Grok, ACP, OpenAI-compatible, … |
| Companion sidecar | `companion/` | Pairing, device allowlist, E2E transport, SSE proxy |
| Relay | `relay/` | Seeds Relay server/client tests |
| Android companion | `android/` | Kotlin + Compose; imported from `android-release/v1.5.0` |
| Phone protocol package | `packages/phone-protocol/` | Shared pairing-link/QR types |
| Connectors | `connector/`, `cloudflare/composio-broker/` | Third-party app integration |

`enterprise/` is upstream source-available code with a separate licence. It was
not used, modified, or relied on for this setup. The server reports the
open-source edition when no licence is configured.

## 2. Toolchain

Verified here:

- Node **24.23.0** (upstream requires Node 24+)
- pnpm **10.33.0** (`packageManager` in `package.json`)
- JDK **17.0.20**
- Android SDK with platform **37** and build-tools **36/37**, `adb`, and an
  Android **API 36** device (OnePlus CPH2613 used for the real-device test)

`package.json` requires Node 24+. If your global Node is older, install Node 24
and put it before the old one on `PATH`. Do not use Node 22 for this checkout if
you want the exact tested environment.

## 3. Install dependencies

```powershell
pnpm install --frozen-lockfile
```

This took about 8 minutes on the test machine. The repository's
`pnpm-workspace.yaml` allows the required `electron` and `esbuild` postinstall
scripts. `core-js`/`workerd` build-script warnings are non-fatal for this app.

If Electron's binary was skipped (for example because the first install hit a
disk-full error), install it explicitly:

```powershell
$electron = "node_modules\.pnpm\electron@43.8.13\node_modules\electron"
Push-Location $electron; node install.js; Pop-Location
```

Disk space: the repository plus dependencies and Android Gradle artifacts need
several GB. The verification machine hit `ENOSPC` once; clearing pnpm/Gradle
caches and retrying fixed it. Do not delete the user's own data folder.

## 4. Start the harness server

Use an isolated data directory. Never point test commands at a live
`~/.openmausbot` while verifying.

```powershell
$env:OMB_DATA_DIR = "C:\Users\YOURNAME\AppData\Local\OpenMausBotLocal"
$env:OMB_PORT = "8799"
$env:OMB_WEBHOOK_PORT = "8800"
$env:OMB_PUBLIC_URL = "http://127.0.0.1:8799"
pnpm dev:server
```

Check health:

```powershell
Invoke-RestMethod http://127.0.0.1:8799/api/health | ConvertTo-Json
```

The first start runs the repository's doctor checks and can take a minute.

The data folder contains the bot registry, SQLite message/runtime stores,
sessions, memory, routine state, and logs. Keep it out of source control.

## 5. Start the desktop UI and Electron shell

In separate terminals:

```powershell
pnpm dev          # Vite → http://127.0.0.1:5199
pnpm dev:desktop  # Electron shell; expects the two processes above
```

`pnpm dev:desktop` downloads the pinned cloudflared helper the first time. If
that is undesirable, launch the shell directly after the UI/server are up:

```powershell
$env:ELECTRON_START_URL = "http://127.0.0.1:5199"
.\node_modules\.bin\electron.cmd .
```

The desktop renderer loads the same UI as the browser and talks to the harness
through Vite's `/api` proxy. The Electron app also owns the companion sidecar,
preload bridge, native menus, computer-use host, and updater in a packaged
build.

## 6. Build the Android companion

The Android source is not on the upstream default branch; it was imported from
`android-release/v1.5.0` (see `UPSTREAM.md`). The Android core tests use the
upstream iOS test fixtures, which were imported alongside it.

```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME

cd android
.\gradlew.bat :core:test :app:testDebugUnitTest :app:assembleDebug
```

A clean build took about 10 minutes. Artifacts:

- `android/app/build/outputs/apk/debug/app-debug.apk`
- `android/app/build/outputs/apk/preview/app-preview.apk` after
  `.\gradlew.bat :app:assemblePreview`

Install the debug build on a connected device:

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

The preview build has application ID `com.openmausbot.companion.preview` and
does not register the release `openmausbot://` pairing deep link, so use the
debug build for the pairing flow described below.

### Known Android test note

On Windows, `:core:test` had one failure out of 604:
`ConnectionTest.zonedIpv6UsesScopedAddressOnTheRealOkHttpConnectPath` (Windows
does not expose the same scoped-link-local IPv6 behaviour in this JVM/OkHttp
path). The app unit tests and APK build pass. See `TEST_REPORT.md`. Do not
weaken the test to make Windows green; treat it as a platform-specific test
gap.

## 7. Pair the phone with the PC

### Normal QR flow (desktop-sidecar build)

On the PC: **Settings → Devices → Phones and tablets → Add a phone**, choose
**This computer** or the Cloud, and show the QR. On the phone: Seeds →
scan the QR → confirm the computer name and address → Pair.

The QR is an `openmausbot://pair?…` link. It carries the one-time
`omb_pair_…` credential, the address, the computer name, and optional
`endpoints`/`e2e` fields. The phone confirms the computer shown before
redeeming the credential. The desktop owns the sidecar and the paired-device
list.

### USB/ADB test path (used for the verification here)

This avoids Wi-Fi and firewall setup while exercising the same app boundary:

```powershell
adb reverse tcp:8799 tcp:8799
```

Mint a pairing invite from the harness running on the PC:

```powershell
$pair = Invoke-RestMethod -Method Post `
  -Uri http://127.0.0.1:8799/api/auth/pairing `
  -ContentType application/json `
  -Body '{"ttlMs":600000,"label":"Android verification"}'
$pair.inviteUrl
```

Deliver the returned `openmausbot://pair?...` URI to the phone (this is the QR
payload):

```powershell
adb shell "am start -a android.intent.action.VIEW -d '$($pair.inviteUrl)'"
```

The convenience wrapper `scripts/local-pair-android.ps1` performs the same
steps (mint, `adb reverse`, wake, deep link, print the one-time code):

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\local-pair-android.ps1 -Port 8799
```

Confirm **Pair with this computer** on the phone. The phone then shows the bot
list and a connected status.

For a server that has no public address, `/api/auth/pairing` returns a
12-character code and a null `inviteUrl`. The native app can consume a
`http(s)://HOST:PORT/pair#code=CODE` link; that link is not registered by the
release manifest (the custom-scheme link is). A desktop-sidecar `openmausbot://`
link is the tested path.

### What to verify

- The confirmation screen shows the expected computer name and address.
- The phone lists the PC's bots.
- A message sent on the phone appears in the PC transcript.
- A reply or tool result from the PC appears in the phone chat.
- Restarting the phone app keeps the saved pairing.
- Revoking the device on the PC makes the phone re-pair.

## 8. Configure a real AI provider

Seeds uses the agent CLIs already installed and signed in on the PC, or
API keys entered in the app.

- **Claude Code**: install `claude` and sign in. This checkout detected Claude
  Code 2.1.198 and `claude-sonnet-5` automatically.
- **Codex / Grok / other CLIs**: install/sign in; they appear in the model
  picker.
- **API providers**: App Settings → AI/providers; keys are write-only in the UI.
- **Custom ACP / OpenAI-compatible**: `~/.openmausbot/config.json` `instances`
  block, or Settings → Engines.

Never put a key in the repository. `.env.local.example` documents optional
environment variables; it is not auto-loaded by the app.

A real Claude turn in this verification reached the provider and returned the
provider's own **“Credit balance is too low”** error. That is an account
credits blocker, not an Seeds failure. Use a funded account/API key or
the repository's fake-engine fixture to exercise the rest of the loop.

## 9. Execute tasks

From the desktop UI, open a bot and type. From the phone, open the bot and use
the composer. For headless verification:

```powershell
pnpm control:omb doctor --url http://127.0.0.1:8799
pnpm control:omb new-bot --name "Local Verify" --url http://127.0.0.1:8799
pnpm control:omb bots --url http://127.0.0.1:8799
pnpm control:omb run --bot BOT_ID --text "Say hello" --wait turn --timeout 5m --url http://127.0.0.1:8799
```

The repository's canonical isolated fixture (fake engine, temporary data) is:

```powershell
node --experimental-strip-types scripts/control-omb.ts launch
```

It prints the URL, PID, data directory, and log path. Run `control:omb` against
that URL for a successful scripted turn without a real provider.

## 10. Persistence and recovery

Stop the server (Ctrl-C or close the desktop app) and start it again with the
same `OMB_DATA_DIR`. Bots, messages, sessions, and settings are stored there.
In the verification, both bots and the phone/desktop message history survived a
forced restart.

The sidecar/relay tests cover reconnect, revocation, and relay drops. Real
Tailscale/relay/hosted connectivity requires the corresponding account and
network and was not configured here.

## 11. Useful checks

```powershell
pnpm typecheck
pnpm check:electron
pnpm test:electron
pnpm build
pnpm build:server
pnpm test:packaged-server
pnpm build:companion
pnpm build:cua:win
pnpm smoke:cua-win
pnpm lint
```

`pnpm build` and `pnpm build:server` pass. `pnpm test:electron` has two
Linux-only AppImage tests that fail on Windows because `mv` is unavailable;
2536 of 2590 tests pass (52 skipped). The built server smoke passes all checks,
and the CUA Windows smoke enumerates 63 tools through a real embedded host.

## 12. Security notes

- Do not expose the harness port directly to the internet.
- The loopback owner is trusted for local development only; a shared server
  uses service trust and sessions.
- A paired phone gets a scoped device token, a default-deny allowlist, SSE
  replay, and revocation.
- The desktop companion sidecar's E2E wire protocol is
  `Noise_NKpsk0_P256_AESGCM_SHA256` over yamux; the relay forwards sealed bytes.
- Pairing credentials are one-time and expiring. Treat QR links as secrets.
- Computer control needs explicit opt-in and the platform safety boundary. The
  CUA host is spawned by Electron, not by the harness.

## 13. Licence and attribution

Seeds is Apache-2.0. Keep `LICENSE`, `NOTICE`, `LICENSING.md`, and
`third_party/` notices with any distribution. `enterprise/` is not Apache-2.0
and was not used here. The Android source and iOS fixtures came from the same
upstream project on a release branch; see `UPSTREAM.md`.
