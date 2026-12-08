<div align="center">

<img src="brand/seeds-readme-banner.png" alt="Seeds — your own team of AI agents, in a chat app" width="100%" />

**Your own team of AI agents, in a chat app.**

Local-first · bring your own model · desktop + Android companion · voice calls that describe what is actually happening

![TypeScript](https://img.shields.io/badge/TypeScript-strict-3178C6?logo=typescript&logoColor=white)
![React](https://img.shields.io/badge/React-19-61DAFB?logo=react&logoColor=black)
![Electron](https://img.shields.io/badge/Electron-desktop-2B2E3A?logo=electron&logoColor=9FEAF9)
![Android](https://img.shields.io/badge/Android-companion-3DDC84?logo=android&logoColor=white)
![License](https://img.shields.io/badge/license-Apache--2.0-blue)
![Hackathon](https://img.shields.io/badge/hackathon-2026-8A2BE2)

[Quick start](#quick-start) · [How it works](#how-it-works) · [Screenshots](#screenshots) · [Security](#security-model) · [License](#license-and-attribution)

</div>

---

## What is Seeds?

Seeds is a local-first chat app where every contact is a **real AI agent**, not a prompt wrapper. Each bot runs on your machine through Claude Code, Codex, Grok, Cursor, a custom ACP agent, or a local/OpenAI-compatible model. It has its own model, memory, working folder, tools, computer, and approval rules.

Put several bots in a room and they become a team: one researches, one builds, one checks, and a chief coordinates. You talk to them like contacts, watch them work, approve what matters, and keep the transcripts and files on your computer.

The Android app is the companion in your pocket: the same bots, chats, calls, approvals, and live computer view, paired to the PC.

> Seeds is an independent project.

## Screenshots

<img src="docs/assets/readme/01-desktop.png" alt="Seeds desktop app with an agent working in a clean conversation" width="100%" />

<sub><b>Desktop:</b> a real agent at work, with the model’s own sentence describing the action and the real result below it.</sub>

## Why Seeds is different

- **Real agents, not a chat façade.** Each bot is an agent process with a model, a workspace, tools, memory, and permissions. Watch the actual commands, files, browser, and computer.
- **A team, not one assistant.** Rooms, delegation, hand-offs, routines, check-backs, shared pages, and a Chief of Staff for coordinating the work.
- **Local-first by default.** The server, transcripts, memory, keys, and files live on your machine. Cloud is optional, not the default.
- **Voice that tells the truth.** During a call, Seeds speaks the assistant’s **own pre-tool sentence** for the action it is about to take. No extra model call, no canned “working on it” loop. One line per action; silence when the model did not say anything useful; the real answer is read when it lands.
- **Your phone, the same team.** Pair the Android companion over Wi-Fi or Tailscale, then chat, call, approve, and watch the computer from anywhere.
- **Bring your own model.** Use an existing Claude Code, Codex, Grok, or Cursor login; an API key; a custom ACP engine; or a local OpenAI-compatible server.
- **Guardrails you can inspect.** Approval levels, exact-command allowlists, a Full access mode with a safety floor, secret redaction, and a bot box around untrusted work.

## How it works

```mermaid
flowchart LR
  Desktop["Desktop app<br/>Electron + React"] --> Server["Seeds server<br/>local TypeScript harness"]
  Phone["Android companion<br/>Kotlin + Compose"] --> Sidecar["Companion sidecar"]
  Sidecar --> Server
  Server --> Providers["Agent models<br/>Claude · Codex · Grok · Cursor · local"]
  Server --> Tools["Tools<br/>files · browser · computer · apps"]
  Server --> Voice["Speech<br/>Sarvam · DeepSeek · Gemini · ElevenLabs · Fish"]
  Server --> Data["Your data<br/>on your computer"]
```

The desktop app owns the local server. The Android app connects to a small companion sidecar, which relays the same conversations and approvals. Away from the LAN, Tailscale gives the phone a private route back to the PC.

Calls are local-first too: the phone speaks with the device’s TTS, or the desktop uses a configured realtime voice provider. The narration line is attached to the tool event by the server, so chat and voice use the same sentence.

## Highlights

| Area | What you get |
|---|---|
| Chat | Multiple bots, rooms, replies, reactions, threads, attachments, search, export |
| Agents | Claude Code, Codex, Grok, Cursor, custom ACP, OpenAI-compatible/local models |
| Work | Files, shell commands, browser, computer use, connected apps, MCP servers |
| Team | Delegation, hand-offs, shared pages, routines, check-backs, a Chief of Staff |
| Voice | Hold-to-talk, live calls, spoken narration of real actions, device or provider TTS |
| Phone | Android companion for chat, calls, approvals, devices, and live screen view |
| Trust | Approval modes, command allowlist, Full access floor, secret redaction, bot box |

## Quick start

### Requirements

- **Node 24+** and **pnpm 10.33+**
- macOS, Windows, or Ubuntu 24.04 x64 for the desktop app
- At least one agent engine installed and signed in — [Claude Code](https://claude.com/claude-code), [Codex](https://github.com/openai/codex), or [Grok](https://x.ai/cli) — or an API key/local model configured in Settings
- **Android Studio / Android SDK** for the phone companion; JDK 17+

### Run the desktop app from source

```sh
git clone https://github.com/VishruthSai123/seeds.git
cd seeds
corepack enable
pnpm install
```

In three terminals:

```sh
pnpm dev:server   # local harness on 127.0.0.1:8799
pnpm dev          # renderer on http://127.0.0.1:5199
pnpm dev:desktop  # Electron shell
```

Or build the installable desktop app:

```sh
pnpm package:win   # Windows
pnpm package:mac   # macOS
pnpm package:linux # Linux
```

The packaged server is embedded, so the installed app needs no separate server process.

### Build the Android companion

```sh
cd android
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows use `.\gradlew.bat`. The APK is at `android/app/build/outputs/apk/debug/app-debug.apk`.

Open Seeds on the phone, choose **Settings → Devices → Pair a device**, and scan the QR code or paste the pairing link from the desktop. For use away from home, enable **Stay connected** and put both devices on the same Tailscale tailnet.

### First run

1. Install or sign in to an agent engine on the PC.
2. Open Seeds, create a bot, and pick its model in **Bot settings**.
3. Choose an approval level. Start with **Ask** if you are trying Seeds for the first time.
4. Send a message. Watch the activity chips; open one to see the exact input and output.
5. Optional: install the Android APK, pair it, and try a call.

Data lives in a local Seeds data folder. Existing installs keep their current data folder and pairing, so upgrades never move bots, transcripts, or devices.

## Configuration

- **Models and engines:** Settings → Models. Install a CLI and sign in, add an API key, or point Seeds at a local OpenAI-compatible endpoint.
- **Speech:** Settings → Voice. Use the device’s TTS or a provider such as Sarvam, DeepSeek, Gemini, ElevenLabs, or Fish.
- **Live calls:** a realtime voice provider is optional. Without one, phone calls use the phone’s TTS and chat/voice still narrate real actions.
- **Phone access:** LAN pairing, QR/deep link, and optional Tailscale for a private away-from-home route.
- **Safety:** per-bot approval mode, exact command allowlists, Full access, and the safety floor are in Settings and Bot settings.

## Security model

Seeds is built for a computer you control, not a shared public service:

- **Approvals:** Ask, Auto-approve, and Full access modes; the safety floor cannot be granted away.
- **Exact commands:** remember a specific command, not a prefix or a wildcard.
- **Secrets:** keys stay in the local vault and are redacted from messages, logs, and call transcripts.
- **Bot box:** a boxed bot cannot read or write outside its workspace by default.
- **Phone pairing:** paired-device tokens, scoped companion routes, and a local loopback owner capability for the desktop.
- **Local-first:** transcripts, bots, files, and keys stay in the data folder unless you explicitly connect a cloud service.

See [`SECURITY.md`](SECURITY.md) and [`docs/approval-levels.md`](docs/approval-levels.md) for the details.

## Project layout

```text
electron/              Desktop shell, windows, tray, updater
server/                Local harness, provider drivers, tools, routes
src/                   React renderer (chat, calls, settings, computer view)
shared/                Wire types, narration, protocol helpers
companion/             Phone sidecar that relays the desktop server
android/               Native Android companion (Kotlin + Compose)
packages/phone-protocol Phone wire types shared with Android
docs/                  Design notes, verification recipes, screenshots
brand/                 Logo tiles, app icons, README banner
site/                  One-page demo/marketing site
```

## Tests

```sh
pnpm typecheck
pnpm lint
pnpm exec vitest run shared/live-narration.test.ts server/live-narration.test.ts \
  src/lib/live-activity.test.ts src/lib/tool-step-label.test.ts
cd android && ./gradlew :core:test :app:testDebugUnitTest
```

The full desktop suite is `pnpm test`. Some server tests need Node 24’s built-in SQLite with FTS5; the packaged Electron app uses that runtime. See [`docs/verification/README.md`](docs/verification/README.md) for the isolated verification harness.

## Hackathon submission

This repository is the 2026 hackathon build of Seeds. The submitted demo is phone-led:

1. Start a conversation with a bot on the desktop.
2. Open the Android companion, pair it, and place a call.
3. Ask the bot to do a real action. The call speaks the assistant’s own sentence for that action, the chat shows the same line on the activity chip, and the final answer is read aloud.
4. Turn Wi-Fi off and repeat on mobile data through Tailscale.

What is intentionally not included in the repository: signing keys, release binaries, private user data, and the captured demo video. Build artifacts are produced locally with the commands above.

## License and attribution

Seeds is open source under the [Apache License 2.0](LICENSE). Seeds is not affiliated with xAI, Meta, OpenAI, or Manus.

Built with care for people who want their own agents, their own computer, and their own data.
