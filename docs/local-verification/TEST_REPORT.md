# Test report (2026-12-02)

This report records what was actually executed and observed on the verification
machine. It is not a claim that untested providers or remote networks work.

## Environment

| Item | Value |
| --- | --- |
| OS | Windows 11 x64 (build 10.0.26300) |
| Node | v24.23.0 (local, outside the repo) |
| pnpm | 10.33.0 (local) |
| JDK | OpenJDK 17.0.20.1 |
| Android SDK | platform 37, build-tools 36.0.0/30.x; ADB device |
| Phone | OnePlus CPH2613, Android API 36, USB debugging |
| Claude Code | 2.1.198, authenticated (`claude.ai` login) |
| Data folder | `%LOCALAPPDATA%\..\local\omb-verify\data` (outside the repo) |
| Upstream | `main` 610f4b3c9cdaf7dbff82db8554b7993ccdf909aa |
| Android source | `android-release/v1.5.0` 16ad4080f20fcd2fb310e27d527ce0f6a36e3724 |

No user production data, team workspace, or paid provider was used. Test data
and evidence live outside the checkout.

## 1. Install and static checks

| Check | Command | Result |
| --- | --- | --- |
| Frozen lockfile install | `pnpm install --frozen-lockfile` | **PASS**, 7m 48s |
| Electron syntax | `pnpm check:electron` | **PASS**, 540 modules |
| Lint | `pnpm lint` | **PASS** |
| Production typecheck + UI build | `pnpm build` | **PASS**, 3m 23s |
| Harness build | `pnpm build:server` | **PASS** |
| Sidecar build | `pnpm build:companion` | **PASS** |
| Packaged server smoke | `pnpm test:packaged-server` | **PASS**, all 14 paths + MCP + doctor + apps + backup + trust + desktop entry |
| CUA stage | `pnpm build:cua:win` | **PASS**, checksum-verified 0.63.3 |
| CUA host smoke | `pnpm smoke:cua-win` | **PASS**, embedded host 0.63.3, 63 tools, clean shutdown |

One environmental issue: the first install hit `ENOSPC` because the machine was
nearly full. After clearing caches the frozen install completed. This is not a
repository defect.

## 2. Harness, desktop, and persistence

| Test | Result | Evidence |
| --- | --- | --- |
| Start harness on 127.0.0.1:8799 | **PASS** | `/api/health` returned `app: openmausbot`, version 0.1.192 |
| Open-source edition | **PASS** | server reported OSS edition; no licence key; enterprise not used |
| Doctor | **PASS** | no problems; Claude available (`claude-sonnet-5`); browser unavailable (agent-browser not installed) |
| Create bot “Local Verify” | **PASS** | `control:omb new-bot` |
| Desktop renderer | **PASS** | Vite + Electron offscreen: “Inbox”, “Seeds”, “Local Verify”, composer, model, conversation |
| Real Electron app shell | **PASS** | `electron .` window title **Seeds** |
| Real Claude turn dispatch | **REACHED PROVIDER, FAILED BY ACCOUNT** | Claude returned “Credit balance is too low” |
| Restart with same data folder | **PASS** | both bots and all messages still present |

**Real-model blocker:** the authenticated Claude account has no credits. The
request was dispatched to the real Claude CLI and its error was persisted and
shown in both desktop and phone UIs. No successful real-model answer is claimed.
No API keys were configured for OpenAI, OpenRouter, xAI, Gemini, DeepSeek, Groq,
Mistral, or others, so those providers were not exercised.

Desktop evidence: [`assets/desktop-ui.png`](assets/desktop-ui.png) (the
onboarding overlay is upstream; the underlying real bot and Claude error are
visible in the captured DOM).

## 3. Pairing protocol (PC side)

Using the live harness with `OMB_PUBLIC_URL=http://127.0.0.1:8799`:

1. `POST /api/auth/pairing` returned a 12-character code, a one-time
   `omb_pair_…` credential, and an `openmausbot://pair?…` invite.
2. `POST /api/pair` with the credential and a device name returned a device
   token and device record.
3. `GET /api/bots` with `Authorization: Bearer <token>` returned both bots.

**Result: PASS.** This is the same exchange the Android app performs. An
invite token is one-time and was consumed; no token is recorded in this report.

## 4. Android companion

Build:

| Item | Result |
| --- | --- |
| `:core:test` | **603/604 pass**; one Windows scoped-IPv6 failure |
| `:app:testDebugUnitTest` | **967/967 pass** |
| `:app:assembleDebug` | **PASS** — 39,152,163-byte APK, SHA-256 `13DC5098349B1C80EB25A0BC4D4EC6B4F7B3547CEF0717DF47D3153BF52DB4F4` |
| `:app:assemblePreview` | **PASS** — 39,151,036-byte APK, SHA-256 `50DF3A204A961BBCF7848DAFF3EE338ED0F1695B87F61DE1B32974470155A627` |
| Install on OnePlus CPH2613 | **PASS** (`adb install -r`) |

The one core failure is
`ConnectionTest.zonedIpv6UsesScopedAddressOnTheRealOkHttpConnectPath`:
Windows/JVM did not produce the expected scoped `Inet6Address` on this OkHttp
path. The test is left unchanged; it is a platform test gap, not a change in
product behavior. The full APK still built and ran.

Real-device pairing and messaging:

| Test | Result |
| --- | --- |
| Deliver the QR payload (`openmausbot://pair?…`) to the app | **PASS** |
| Confirmation screen shows PC name and address | **PASS** |
| Tap “Pair with this computer” | **PASS**; phone showed connected state |
| Retrieve bots from the PC | **PASS**; Local Verify and Seeds listed |
| Read PC transcript on the phone | **PASS**; real Claude error visible |
| Send “Hello from the Android phone” from the phone | **PASS**; PC transcript received it |
| PC-side agent result returned to the phone | **PASS** (the result was the real Claude credit error) |
| Pair a second computer (fixture server) | **PASS**; “Fixture Starter” listed |
| Send “Mobile fake turn” to fixture bot | **PASS**; PC ran Bash, replied “hello from fake claude” |
| PC transcript matches phone | **PASS**; `user: Mobile fake turn`, `bot: hello from fake claude`, Bash ×1 |

**Acceptance loop was demonstrated end-to-end** with the upstream fake engine:
phone → paired PC → harness → agent turn → Bash tool → streamed reply → phone.
The real-model variant stopped at the provider's credit check.

Evidence:

- [`assets/android-real-claude-error.png`](assets/android-real-claude-error.png)
  — phone paired to the real PC and showing the provider error after a message.
- [`assets/android-fixture-success.png`](assets/android-fixture-success.png)
  — phone showing “Mobile fake turn”, “hello from fake claude”, and the Bash
  tool card.

The pairing used the **same custom-scheme QR payload** as the camera scanner;
the payload was delivered with `adb shell am start` rather than a camera. The
camera scan itself and a physical Wi-Fi/Tailscale/relay connection were not
exercised.

## 5. Automated protocol tests

| Test | Result |
| --- | --- |
| `companion/test/e2e/sidecar.test.ts` + `server/pairing-base.test.ts` + `server/phone-relay.test.ts` + `server/phones.e2e.test.ts` (first run) | 36/38 pass; 2 relay timing assertions failed under load |
| Sidecar suite retry | **9/9 pass** |
| Electron node tests | 2536 pass, 2 fail, 52 skipped (2590 total) |

The two Electron failures are Linux AppImage updater tests
(`electron/vendor-updater.node-test.mjs`) executed on Windows; they call the
Unix `mv` command, which does not exist. They are platform-inapplicable, not
desktop regressions.

The two first-run relay failures were a 182 ms vs 200 ms timing assertion and a
wait timeout in the same real-relay suite; the retry passed all 9. Recorded as
load-sensitive test flake, not a product failure.

## 6. Computer use

The Windows CUA pipeline was staged and run:

```text
embedded host started: pid …, driverVersion 0.63.3, contractVersion 0.9.0
Windows confirms the background daemon has no console
CLI proxy connected to background daemon: 63 tools
Cua Driver embedded host closed its lifetime pipe; shutting down.
smoke:cua-win OK — staged bundle drives a real embedded host
```

**PASS for infrastructure:** checksum-verified binary, no-console daemon,
embedded host, 63 MCP tools, clean shutdown. Actual screen capture or input
control of the user's desktop was **not** performed (the smoke deliberately
does not capture or input; explicit user consent is required for real control).
Cloud/Boat and Local VM computers were not started because no provider account
was configured.

## 7. Remote connectivity and integrations

Not verified as live integrations:

- Tailscale / tailnet host-client sharing: no Tailscale account/network was
  configured.
- Seeds Relay / hosted endpoint: the relay E2E tests pass against the
  repository's local relay fixture, but no hosted control-plane account or
  public endpoint was used.
- Cloudflare tunnel / public URL: not configured.
- Composio, Boat, 1Password, email/calendar/Slack/Postiz/X: no accounts or keys
  were available. The code paths and unit/fixture coverage were not claimed as
  live-tested.

The local/USB pairing path is fully authenticated and was tested. No
unauthenticated computer-control port was exposed; the harness stayed on
loopback and the phone reached it through `adb reverse` in the test.

## 8. Known limitations

1. **No successful real-model turn.** Claude reached the provider but the
   account has no credits. Add credits or a funded API key to complete a real
   model answer.
2. **No API-key providers configured.** OpenAI/OpenRouter/xAI/Gemini/DeepSeek/
   Groq/Mistral and Codex/Grok CLIs were not available/tested.
3. **Android source is a release-branch import.** `main` does not contain
   `android/`; this checkout pins `android-release/v1.5.0`. Future server
   protocol changes need an Android `:core` sync.
4. **One Windows-only Android core test fails** (scoped IPv6). 603/604 pass;
   app tests 967/967.
5. **Two Electron tests are Linux AppImage updater tests** and fail on Windows
   because `mv` is absent. 2536/2590 pass, 52 skipped.
6. **No camera QR scan or Wi-Fi/Tailscale/relay live test.** The QR payload and
   secure pairing exchange were tested over USB/ADB loopback.
7. **No desktop installer.** `pnpm build`, `build:server`, `build:companion`,
   `build:cua:win`, and packaged-server smoke pass; `package:win`/NSIS and
   release signing were not run.
8. **Computer-use control is not exercised**, only the embedded host and tool
   enumeration. Real desktop input needs explicit consent.
9. **Third-party integrations are unconfigured**, so their live auth, scopes,
   tool execution, and revocation are not claimed.
10. **Push notifications and closed-app delivery** were not tested; the Android
    UI notes that closed-app push needs a separate push-relay release.
11. The first relay test run was timing-flaky; the retry passed. CI should run
    the suite on a quiet machine.
