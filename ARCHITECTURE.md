# Architecture

## Overview

Seeds is a local-first agent workspace with three cooperating surfaces:

1. **Desktop** - Electron main process and a React renderer.
2. **Server** - a TypeScript harness on the same machine; it owns agents, tools, permissions, transcripts, and speech.
3. **Phone** - a native Android companion that talks to a small sidecar, which relays the same server.

```text
Electron + React (desktop)
        |
        v
Local Seeds server (TypeScript)
  |-- agent drivers (Claude, Codex, Grok, Cursor, ACP, local)
  |-- tools (files, shell, browser, computer, connected apps)
  |-- permissions and approvals
  |-- transcripts, memory, speech
        ^
        |
Companion sidecar <---- Android companion (Kotlin + Compose)
```

## Narration sequence

The hackathon feature is deliberately small and has no second model call.

```text
assistant text delta
        |
        v
AssistantNarrationTracker (server/live-narration.ts)
  - keeps the last assistant text per thread
  - consumes one sentence per action
        |
        v
narrationFromAssistantText (shared/live-narration.ts)
  - first-person, action-related sentence
  - rejects results, URLs, commands, JSON, secrets
  - infers the action kind from the tool name when the event has no step
        |
        v
activity message: tool.narration + stable itemId
        |
        +--> chat activity chip (desktop and Android)
        |
        +--> live call controller -> commentary -> voice
        |
        +--> phone CallRules -> local TTS
```

### Why it is one line

`AssistantNarrationTracker.forTool` clears the stored text after it returns a narration. The next tool in the same turn has no new sentence, so it stays silent. This is what prevents a generic "running a command" loop.

### Why it is synchronized

The server attaches the same `narration` string to the stored activity that the chat renders and the call reads. The Android `ToolActivity` model carries `narration` and `itemId`; `CallRules` prefers narration, dedupes by key, and only speaks a still-running action.

## Server boundaries

- `server/index.ts` is the composition root: it owns the event bus, attaches narration at `item.started`, persists messages, and broadcasts runtime events.
- `server/live-call-controller.ts` owns call state and speech. It speaks narration as `commentary`, closes narration when the terminal answer is spoken, and resets per work period.
- `server/request-auth.ts` is the security boundary for loopback, sessions, companion tokens, and owner capabilities.
- `shared/` contains wire contracts and pure logic that both the server and the renderer can import.

## Desktop boundaries

- `src/components/CallView.tsx` is the desktop call UI and speech loop.
- `src/lib/live-activity.ts` and `src/lib/friendly-activity.ts` turn a running tool into the live/working line.
- `src/components/ToolActivity.tsx` and `src/lib/tool-step-label.ts` render the activity chip.
- `src/state/store.tsx` defines the message/tool wire shape used by the renderer.

## Phone boundaries

- `android/core/.../Models.kt` decodes the wire, including `narration` and `itemId`.
- `CallRules.kt` is pure call decision logic; it prefers narration, dedupes by action key, and waits for a terminal answer.
- `CallScreen.kt` owns the microphone, TTS, live status, and the call UI.
- `MessageRow.kt` renders the chat activity chip with the same narration.

## Failure behavior

- No assistant sentence -> no narration -> silence for that action.
- A result sentence -> rejected.
- A second action with no new sentence -> silent.
- The final answer -> spoken as a terminal reply, not as progress.
- A permission card or question -> announced separately; narration waits.
- A reconnect or duplicate event -> the `itemId` key prevents a second spoken line.

## Data and trust

Data stays on the machine that runs the server. The Android app is a companion; it does not run agents. Away-from-home access is a private Tailscale route back to the PC, not a public tunnel.
