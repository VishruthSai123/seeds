<div align="center">

<img src="brand/seeds-readme-banner.png" alt="Seeds - your own team of AI agents, in a chat app" width="100%" />

**Your own team of AI agents, in a chat app.**

Local-first · bring your own model · desktop + Android companion · voice calls that describe real actions

![TypeScript](https://img.shields.io/badge/TypeScript-strict-3178C6?logo=typescript&logoColor=white)
![React](https://img.shields.io/badge/React-19-61DAFB?logo=react&logoColor=black)
![Electron](https://img.shields.io/badge/Electron-desktop-2B2E3A?logo=electron&logoColor=9FEAF9)
![Android](https://img.shields.io/badge/Android-companion-3DDC84?logo=android&logoColor=white)
![License](https://img.shields.io/badge/license-Apache--2.0-blue)
[![Quality](https://github.com/VishruthSai123/seeds/actions/workflows/quality.yml/badge.svg)](https://github.com/VishruthSai123/seeds/actions/workflows/quality.yml)

[Evaluation guide](EVALUATION.md) · [Architecture](ARCHITECTURE.md) · [Code map](CODE_MAP.md) · [Testing](TESTING.md) · [Accessibility](ACCESSIBILITY.md) · [Security](SECURITY.md) · [Live site](https://seeds-ai.vercel.app/)

</div>

---

## What is Seeds?

Seeds is a local-first chat app where every contact is a **real AI agent**, not a prompt wrapper. Each bot runs on your machine through Claude Code, Codex, Grok, Cursor, a custom ACP agent, or a local/OpenAI-compatible model. It has its own model, memory, working folder, tools, computer, and approval rules.

Put several bots in a room and they become a team: one researches, one builds, one checks, and a chief coordinates. You talk to them like contacts, watch them work, approve what matters, and keep the transcripts and files on your computer.

The Android app is the companion in your pocket: the same bots, chats, calls, approvals, and live computer view, paired to the PC.

## The hackathon feature: truthful call narration

During a call, Seeds speaks the assistant's **own pre-tool sentence** for the action it is about to take. There is no extra model call, no canned progress loop, and no generic "working on it" line.

- The server extracts the sentence from the assistant text that streams before a tool call.
- It attaches that sentence to the tool activity as `narration`.
- The call speaks it once, at the action, then reads the real terminal answer.
- A second tool with no new sentence stays silent.
- Result sentences, URLs, commands, JSON, and leaked secrets are rejected.
- Phone and desktop use the same field, so chat and voice stay synchronized.

Read the implementation in [`CODE_MAP.md`](CODE_MAP.md), or start with [`shared/live-narration.ts`](shared/live-narration.ts) and [`server/live-narration.ts`](server/live-narration.ts).

The real-time call flow, event contract, and limits are in [`docs/call-narration.md`](docs/call-narration.md).

## Screenshot

<img src="docs/assets/readme/01-desktop.png" alt="Seeds desktop app with a real agent working" width="100%" />

<sub><b>Desktop:</b> a real agent at work, with the model's own sentence describing the action and the real result below it.</sub>

## Architecture

```mermaid
flowchart LR
  Desktop["Desktop<br/>Electron + React"] --> Server["Seeds server<br/>local TypeScript harness"]
  Phone["Android companion<br/>Kotlin + Compose"] --> Sidecar["Companion sidecar"]
  Sidecar --> Server
  Server --> Providers["Agent models<br/>Claude - Codex - Grok - Cursor - local"]
  Server --> Tools["Tools<br/>files - browser - computer - apps"]
  Server --> Voice["Speech<br/>device TTS or realtime voice"]
  Server --> Data["Your data<br/>on your computer"]
```

The desktop app owns the local server. The Android app connects to a small companion sidecar that relays the same conversations and approvals. Away from the LAN, Tailscale gives the phone a private route back to the PC.

See [`ARCHITECTURE.md`](ARCHITECTURE.md) for the module boundaries and the narration sequence.

## Quick start

### Requirements

- **Node 24+** and **pnpm 10.33+**
- macOS, Windows, or Ubuntu 24.04 x64
- At least one agent engine installed and signed in, or an API key/local model configured in Settings

### Desktop

```sh
corepack enable
pnpm install
```

In three terminals:

```sh
pnpm dev:server   # local harness on 127.0.0.1:8799
pnpm dev          # renderer on http://127.0.0.1:5199
pnpm dev:desktop  # Electron shell
```

### Android

```sh
cd android
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows use `.\gradlew.bat`.

### First run

1. Install or sign in to an agent engine on the PC.
2. Open Seeds, create a bot, and pick its model in **Bot settings**.
3. Choose an approval level. Start with **Ask**.
4. Send a message. Open an activity chip to see the exact input and output.
5. Optional: pair the Android app and try a call.

Data lives in a local Seeds data folder. Existing installs keep their current folder and pairing.

## Testing

The feature has a zero-dependency check that runs the real extractor:

```sh
node --experimental-strip-types scripts/verify-narration.ts
```

It asserts the contract above in seconds and is what CI runs on every push. The full desktop, server, and Android suites and their focused commands are in [`TESTING.md`](TESTING.md).

## Security and accessibility

- **Security:** approvals, exact-command allowlists, the Full access safety floor, secret redaction, bot box, paired-device tokens, and local-first data. See [`SECURITY.md`](SECURITY.md).
- **Accessibility:** live regions for narration/status, accessible call controls, keyboard and focus handling, reduced-motion support, and TalkBack semantics. See [`ACCESSIBILITY.md`](ACCESSIBILITY.md).

## Evaluation

The rubric-aligned evidence map is in [`EVALUATION.md`](EVALUATION.md). It covers:

- Code Quality
- Security
- Efficiency
- Testing
- Accessibility
- Problem Statement Alignment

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

## License

Seeds is open source under the [Apache License 2.0](LICENSE). Required copyright and component notices are in [NOTICE](NOTICE). Seeds is not affiliated with xAI, Meta, OpenAI, or Manus.
