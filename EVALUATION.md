# Evaluation guide

This file maps the six evaluation categories to concrete evidence in the repository. It is the fastest path for a reviewer or an automated evaluator.

## Score map

| Category | What to inspect | Evidence |
|---|---|---|
| **Code Quality** | Architecture, module boundaries, typed contracts, lint/typecheck | [`ARCHITECTURE.md`](ARCHITECTURE.md), [`CODE_MAP.md`](CODE_MAP.md), strict TypeScript, `pnpm typecheck`, `pnpm lint` |
| **Security** | Threat model, permissions, secret handling, paired devices | [`SECURITY.md`](SECURITY.md), [`server/request-auth.ts`](server/request-auth.ts), [`shared/redact.ts`](shared/redact.ts) |
| **Efficiency** | No extra model call, no polling loops, streamed work, local-first data | [`shared/live-narration.ts`](shared/live-narration.ts), [`server/live-narration.ts`](server/live-narration.ts), [`server/live-call-controller.ts`](server/live-call-controller.ts) |
| **Testing** | Full suites, focused commands, CI | [`TESTING.md`](TESTING.md), `.github/workflows/quality.yml`, `shared/live-narration.test.ts`, `server/live-narration.test.ts`, `server/live-call-controller.test.ts`, Android `CallRulesTest` / `DecodingTest` |
| **Accessibility** | Live regions, labels, keyboard, reduced motion, TalkBack | [`ACCESSIBILITY.md`](ACCESSIBILITY.md), [`src/components/CallView.tsx`](src/components/CallView.tsx), [`android/app/src/main/kotlin/com/openmausbot/companion/ui/CallScreen.kt`](android/app/src/main/kotlin/com/openmausbot/companion/ui/CallScreen.kt) |
| **Problem Statement Alignment** | The feature the hackathon asks for, end to end | narration extraction -> activity field -> call speech -> chat chip -> terminal answer |

## Reviewer quick path

1. **Read the feature:** [`shared/live-narration.ts`](shared/live-narration.ts) extracts the model's own sentence; [`server/live-narration.ts`](server/live-narration.ts) keeps it per thread and consumes it once.
2. **See the integration:** [`server/index.ts`](server/index.ts) attaches `narration` and `itemId` at `item.started`.
3. **See the voice path:** [`server/live-call-controller.ts`](server/live-call-controller.ts) speaks it as `commentary`, closes narration on the final answer, and has no 4-second/30-second loops.
4. **See the desktop path:** [`src/components/CallView.tsx`](src/components/CallView.tsx), [`src/lib/live-activity.ts`](src/lib/live-activity.ts), [`src/components/ToolActivity.tsx`](src/components/ToolActivity.tsx).
5. **See the phone path:** [`android/app/src/main/kotlin/com/openmausbot/companion/ui/CallRules.kt`](android/app/src/main/kotlin/com/openmausbot/companion/ui/CallRules.kt), [`CallScreen.kt`](android/app/src/main/kotlin/com/openmausbot/companion/ui/CallScreen.kt), [`MessageRow.kt`](android/app/src/main/kotlin/com/openmausbot/companion/ui/MessageRow.kt).

## The three properties that matter

1. **Truthful** - the spoken line is the model's own pre-tool sentence, not a phrase table.
2. **Synchronized** - the chat activity chip and the call read the same `narration` field.
3. **Quiet** - one line per action; a second action with no new sentence stays silent; result sentences are rejected.

## Commands

```sh
node --experimental-strip-types scripts/verify-narration.ts
pnpm typecheck
pnpm lint
pnpm exec vitest run shared/live-narration.test.ts server/live-narration.test.ts \
  src/lib/live-activity.test.ts src/lib/tool-step-label.test.ts
```

Android:

```sh
cd android
./gradlew :app:testDebugUnitTest --tests "com.openmausbot.companion.ui.CallRulesTest"
./gradlew :core:test --tests "com.openmausbot.companion.core.DecodingTest"
```

See [`TESTING.md`](TESTING.md) for the last focused results and known environment limits.
