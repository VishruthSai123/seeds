# Code map

The feature is intentionally traceable from the model's words to the phone speaker.

| Concern | File | Responsibility |
|---|---|---|
| Sentence extraction | `shared/live-narration.ts` | Picks the model's own pre-tool sentence, rejects results/unsafe text, infers the activity kind, builds a stable key. |
| Per-thread memory | `server/live-narration.ts` | Keeps assistant text as it streams, consumes one sentence per action, resets per turn. |
| Server attachment | `server/index.ts` | Writes `tool.narration` and `itemId` when a tool starts. |
| Call speech | `server/live-call-controller.ts` | Speaks narration as `commentary`; terminal answers are separate; no progress timers. |
| Desktop call UI | `src/components/CallView.tsx` | Speaks/displays the same line; terminal-only replies; keyboard and live status. |
| Desktop live line | `src/lib/live-activity.ts`, `src/lib/friendly-activity.ts` | Prefers the model's sentence for the working/status line. |
| Desktop chip | `src/components/ToolActivity.tsx`, `src/lib/tool-step-label.ts` | Shows the narration on the activity chip. |
| Room calls | `src/components/GroupCallBody.tsx` | Speaks terminal room replies and narration. |
| Export | `src/lib/export-transcript.ts` | Keeps narration in exported transcripts. |
| Phone decode | `android/core/src/main/kotlin/com/openmausbot/companion/core/Models.kt` | Decodes `narration` and `itemId`. |
| Phone rules | `android/app/src/main/kotlin/com/openmausbot/companion/ui/CallRules.kt` | Prefers narration, dedupes, waits for the terminal answer, stays silent without a line. |
| Phone UI | `android/app/src/main/kotlin/com/openmausbot/companion/ui/CallScreen.kt` | TTS, live status, accessible controls. |
| Phone chip | `android/app/src/main/kotlin/com/openmausbot/companion/ui/MessageRow.kt` | Renders the same narration in chat. |
| Wire contract | `packages/phone-protocol/src/wire-tool.ts` | `narration`, `itemId`, and the existing tool fields. |
| Security | `server/request-auth.ts`, `shared/redact.ts` | Loopback/session/companion boundaries; secret redaction. |

## Tests

| Area | File |
|---|---|
| Zero-dependency contract check | `scripts/verify-narration.ts` |
| Extraction and keying | `shared/live-narration.test.ts` |
| Per-thread tracker | `server/live-narration.test.ts` |
| Call narration, dedupe, no timer | `server/live-call-controller.test.ts` |
| Desktop live label | `src/lib/live-activity.test.ts` |
| Desktop chip | `src/lib/tool-step-label.test.ts` |
| Android call rules | `android/app/src/test/kotlin/com/openmausbot/companion/ui/CallRulesTest.kt` |
| Android wire decode | `android/core/src/test/kotlin/com/openmausbot/companion/core/DecodingTest.kt` |
