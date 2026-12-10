# Call narration

Seeds' call should sound aware of the work without inventing it. This document
is the contract for real-time call narration.

## Why start and end alone went silent

The assistant's pre-tool sentence is extracted from the streamed text and
attached to one tool activity. `AssistantNarrationTracker.forTool` consumes that
sentence after the first action, by design: one sentence narrates one action.
During a long tool loop the model often emits no new prose, so later tools had
no `narration` and the call had nothing to say. The Android call also read the
activity messages directly, without a rate limit, so the opposite failure was
possible when every tool did carry a line.

## Chosen approach: hybrid, no extra model call

1. **The assistant's own sentence first.** It is truthful by construction and
   already passes the extractor's result/URL/command/JSON/secret checks.
2. **A local intent composer second.** When no sentence exists, the line is
   composed from the person's request and the tool's real activity: one
   imperative is read from the last user message ("open Notepad", "run the
   tests", "check my downloads"), then joined with the activity and elapsed
   time. "Opening Notepad now." / "The tests are still running; I'll tell you
   when they return." / "Checking your downloads folder now."
3. **A fixed line only as the last resort**, when there is no safe request or
   target. Paths, commands, URLs, secrets and result claims are refused; if
   nothing safe remains, the call stays silent. Fixed words are not the
   primary path, and identical normalised text is never spoken twice.

Trade-offs:

| Approach | Truthfulness | Latency | Cost | Naturalness |
|---|---|---|---|---|
| Assistant text only | High | Until the next model sentence | None | Highest |
| **Hybrid (chosen)** | **High** | **Immediate start; 12s progress** | **None** | **High** |
| Local summarizer | Medium | Local | CPU | Medium |
| Small model call | Medium | Network + model | Per update | High |
| Event fallback only | High for activity, generic wording | Immediate | None | Medium |

A model summarizer was rejected: it adds a call per update, can invent causality
the events do not prove, and is unnecessary while the assistant's own sentence
and the person's request are already available. The composer is deterministic,
so it cannot hallucinate a tool result; its only inputs are redacted text and
the activity the server already saw.

## Event contract

`CallNarrationEvent` (shared/phone wire):

- `phase`: `start`, `progress`, or `end`
- `priority`: `end` 200 > `start` 100 > `finish` 75 > `progress` 50
- `seq`: monotonic per call/thread
- `key`: stable action identity; the phone speaks one line per key
- `at`: epoch ms when the activity happened
- `expiresAt`: progress expires in 20s, start in 30s, end in 60s
- `text`: the line; an end event carries empty text because the terminal answer
  message is the summary and is spoken by the existing answer path
- `messageId`: the activity or terminal message this belongs to, when known
- a finish line is a `progress` event with `priority` 75, held for 800 ms so a
  terminal answer can cancel it

## Server state machine

`CallNarrationState` is pure and shared; `createCallNarrationHub` owns one state
per active thread and a one-second timer.

| Moment | Behaviour |
|---|---|
| First tool starts | Emit `start` immediately with the assistant sentence or composed line. |
| Later tool starts | Replace the pending candidate; do not speak each one. |
| Timer | Emit the latest candidate only if it is new, at most once per 12s, and not older than 20s. |
| A tool finishes after 6s | Hold "That step is finished; I'm checking what came back." for 800ms; a final answer cancels it. |
| Approval/question opens | Pause: drop the queued candidate; the card is announced instead. |
| Turn completes | Emit `end`, clear pending progress, stop the timer. |
| A stale/replayed event | The phone drops it by key, sequence, or expiry. |

The timer never invents a line: with no new activity it emits nothing. Start and
end are never dropped by the rate limit; only progress is rate-limited.

## Phone playback

- `Session` exposes `callNarrations` as an ephemeral `SharedFlow`; it is not
  written into the chat transcript.
- `CallScreen` holds the highest-priority pending event. It speaks only when the
  speaker and the person are quiet and no approval/question card is pending.
- `CallRules.narrationAction` enforces expiry, key dedupe, phase, and silence
  while the person speaks. Start/end are never spoken over the person; they
  wait, then the terminal answer is spoken after the last progress line.
- Barge-in stops the current clip and bumps the speech generation; a held
  progress event is dropped rather than resumed over the new turn.
- Once a server narration event has been seen, the older message-derived
  progress path is disabled, so the server's 12-second rate limit cannot be
  bypassed by activity messages. Older servers that send no events keep the
  message path.
- Assistant text is synthesized sentence by sentence while it streams; the
  first clip plays before the rest are synthesized. A final answer that is a
  suffix of the stream is anchored there, so pre-tool prose does not make the
  phone skip the answer.
- Partials are short overlapping REST transcriptions (900ms apart, four per
  turn, first eight seconds) on the same Sarvam key and route, not a provider
  audio stream. They give the call real words and a real level before the final
  clip; the final transcript always replaces them.

## Consistency and limits

- Desktop chat reads the same activity messages; the phone's narration text is
  the same assistant sentence, not a second summary.
- The desktop Live call keeps its provider voice; both use the same activity
  source. The event is additive, so older clients ignore it.
- A provider that sends neither a sentence nor a `step` gets only the tool-name
  fallback, which may be generic; if even that is unsafe, silence is correct.
- Absolute `expiresAt` assumes reasonable device clock alignment; progress
  drops are conservative.
- No extra model call, no raw output, no secret, URL, command or result is read.
- The terminal answer remains the one spoken summary; an end event never
  duplicates it.

## Verification

```sh
pnpm exec vitest run shared/call-narration.test.ts server/call-narration-hub.test.ts
cd android
./gradlew :app:testDebugUnitTest --tests "com.openmausbot.companion.ui.CallRulesTest" --tests "com.openmausbot.companion.ui.CallFlowTest"
```

The tests cover start/progress/finish/end ordering, 12-second coalescing,
stale rejection, same-key and same-text dedupe, unsafe/result text rejection,
intent composition, quiet playback, expiry, final-answer cancellation, stream
chunk cuts, and the terminal answer anchored inside the stream. A two-minute real call should be checked
on Wi-Fi and mobile data: short updates while tools are actually running, no
updates while an approval is open, and the final answer after the last update.
