# Call state, latency, and narration

This is the design note for the phone call: what was broken, the state machine
that replaces it, the latency budget, and how progress is chosen. The contract
for narration events is in [`call-narration.md`](call-narration.md).

## Audit: why “Listening” was a dead end

The call had four UI labels (`LISTENING`, `SENDING`, `WORKING`, `SPEAKING`) and
no transitions with deadlines. `LISTENING` was set by `listen()` and only left
when a turn completed or the bot spoke. It was not tied to a live microphone.

1. **The microphone could be closed while the UI still said Listening.**
   `SarvamDictation` is bound to the screen lifecycle, and `onStop` called
   `stop()`, which dropped the turn callback. Backgrounding the app, locking the
   screen, or an audio-focus loss therefore closed the mic and left the call in
   `LISTENING` forever. Nothing watched `isListening` to reopen it.
2. **A failed start could loop or hang.** A start failure delivered an empty
   transcript through the turn callback, which called `listen()` again
   immediately. A permanent failure (no microphone, permission revoked) became a
   hot retry loop; an audio interruption dropped the callback instead.
3. **There were no partial transcripts and no input activity.** The recorder
   uploaded one clip only after 850 ms of silence. `transcript` changed once, at
   the final result. The person speaking produced no visible change at all.
4. **Transcribing was still labelled Listening.** `isStarting` was true during
   the upload, but the phase did not change, so a slow transcription looked
   exactly like a microphone that heard nothing.
5. **The call waited for the entire spoken reply before the first sound.** The
   phone called `prepareSpeech`, then fetched every TTS utterance sequentially,
   collected all clips, and only then called `CallSpeaker.speak(clips)`. A
   five-sentence answer delayed its first word until the fifth synthesis
   finished.
6. **A barge-in only worked where echo cancellation existed.** The monitor
   refused to open otherwise, and the UI still offered “Say anything to
   interrupt.” Tap-to-interrupt worked; voice did not.
7. **The narration fallback repeated itself.** The phone deduplicated by tool
   `itemId`, which is different for every tool call, so “Running a command.”
   could be spoken for each one. The server had a 12-second coalescer but its
   fallback words did not use the person's request.

## State machine

`CallFlow` (Android, pure) owns the phase. Audio, network and turn events are
inputs; phases are not set directly by the UI.

```
IDLE
 └─ open ─────────────► CONNECTING
                          ├─ session live ─► READY ─► LISTENING
                          └─ 15 s ─────────► ERROR
LISTENING ◄───────────────┐
 ├─ VAD start ─► USER_SPEAKING
 ├─ mic closed > 1.5 s ──► LISTENING (restart capture)
 └─ 90 s quiet ──────────► still LISTENING, “Still here”
USER_SPEAKING
 ├─ endpoint / tap ──────► TRANSCRIBING
 └─ 4 s no speech ───────► LISTENING
TRANSCRIBING
 ├─ final transcript ────► THINKING
 └─ 12 s ────────────────► ERROR (retry once, then listen)
THINKING
 ├─ first streamed text ─► AGENT_SPEAKING
 ├─ turn ends silently ──► LISTENING
 └─ turn start timeout ──► THINKING with “still waiting” (no spinner lie)
AGENT_SPEAKING
 ├─ playback ends ───────► LISTENING
 ├─ VAD / tap ───────────► INTERRUPTED ─► LISTENING
 └─ 120 s ───────────────► LISTENING (runaway guard)
any ── network lost ─────► RECONNECTING
RECONNECTING
 ├─ session live ────────► READY (then listen; no audio replay)
 └─ 45 s ────────────────► ERROR
ERROR
 ├─ retry / tap ─────────► READY
 └─ mic permission ──────► ERROR with Settings instruction
```

Every phase has an entry timestamp. A 250 ms watchdog checks liveness:

| Phase | Watchdog |
|---|---|
| `CONNECTING` | 15 s without live session → `ERROR` |
| `READY` | 2 s without a mic start → `LISTENING` |
| `LISTENING` | mic neither starting nor listening for 1.5 s → restart; 5 s stuck starting → `ERROR`; 90 s quiet keeps the line open with “Still here” |
| `USER_SPEAKING` | no level and no partial for 4 s → `LISTENING` |
| `TRANSCRIBING` | 8 s → stop and listen again once; 12 s → `ERROR` |
| `THINKING` | 8 s without a turn and not busy → `LISTENING` with a note; long turns stay `THINKING` and are narrated |
| `AGENT_SPEAKING` | no audio and no synthesis for 1.5 s → `LISTENING`; 120 s hard stop |
| `INTERRUPTED` | 250 ms → `LISTENING` |
| `RECONNECTING` | 45 s → `ERROR` |

Transitions with no path out are a test failure. Barge-in and network loss are
allowed from every phase.

### Desktop agreement

The desktop and the phone read the same source of truth: the turn lifecycle and
its activity messages on the SSE stream, plus the server's `call.narration`
events. The phone never invents “working” from a local timer; it moves to
`THINKING` only after a final transcript is sent, stays there while the server
says the bot is busy, and returns to listening when the terminal message
arrives. `end` narration cancels pending progress on both sides. A reconnect
resumes from the SSE cursor, so neither side re-reads old activity.

## Latency budget and baseline

The path:

```
Android mic → VAD/endpoint → Sarvam STT (on the paired PC)
→ server → agent runtime → assistant text deltas
→ narration choice → Sarvam TTS → Android playback
```

Baseline from the code path before this change (LAN, warm provider):

| Stage | Before | Budget |
|---|---|---|
| VAD onset feedback | none visible | ≤ 100 ms |
| End-of-turn silence | 850 ms | 550 ms |
| Partial transcript | never | ≤ 1.2 s after speech starts |
| Final transcript | upload + one REST call, no budget | ≤ 1.4 s p50 / 2.2 s p95 |
| First spoken response after final transcript | whole reply TTS, often 3–8 s | ≤ 1.0 s p50 / 2.0 s p95 where the model starts promptly |
| First TTS chunk | after every utterance was fetched | ≤ 1.5 s p50; provider-bound, hard capped at 15 s per clip |
| First audible acknowledgement | none | 1.2 s after a request if the provider has not produced a clip |
| Progress after a real tool event | 12 s coalescer + message path | ≤ 1 s to `speech_request`; 12 s rate limit for later progress |
| Barge-in stop | next 320-sample frame + stop call | ≤ 120 ms |
| Reconnect state | no state to restore | ≤ 2 s after the route is live |

The 2.0 s p95 for the first response is a model-time bound, not an audio-bound
one. The phone starts synthesizing the first streamed sentence immediately and
plays a pre-warmed, truthful acknowledgement if the model has produced no text
after 900 ms. Progress cannot be faster than the tool event that grounds it.

## Narration

1. **The assistant's own pre-tool sentence wins.** It is truthful and already
   passes the result/URL/command/JSON/secret filters.
2. **Otherwise a local intent composer.** The server passes the person's last
   request with the activity. `groundedCallNarration` extracts one imperative
   (“open Notepad”, “run the tests”, “check my downloads”) and composes a line
   from the verb, the object, the activity and elapsed time:
   “Opening Notepad now.” / “The tests are still running; I'll tell you when
   they return.” / “Checking your downloads folder now.”
3. **A fixed phrase is only the last resort**, when there is no safe intent or
   target. It never names a command, path, URL, JSON, secret or result.
4. **Deduplication is by normalised text as well as key.** Two different tools
   that would say the same sentence produce one line.
5. **Start and end outrank progress.** Start is immediate. Progress is coalesced
   to at most one line per 12 s and dropped after 20 s. A tool completion
   (“That step finished; I'm checking what came back.”) is held for one second,
   then cancelled if the final answer arrives first.
6. **The phone never bypasses the server limit.** Once any `call.narration`
   event is seen, message-derived progress is disabled.

No model call, no new cloud dependency, no audio or text leaves the paired
computer except the existing Sarvam requests. A model summarizer was rejected:
it adds a call per update, can invent causality, and is slower than the state
the server already has.

## What Gemini Live and streaming STT changed

Gemini Live's useful lessons are architectural, not a reason to adopt it:

- A stateful audio session with **automatic VAD and explicit activity
  start/end** is the right model. The UI must show input activity and partial
  transcription, not a static label.
- **Interruption is a first-class event.** The client stops playback
  immediately and starts listening; it does not wait for the model.
- **Session resumption** restores context, not audio. Our SSE cursor already
  provides this; the call must not replay old clips.
- **Latency comes from streaming every stage.** Audio in, transcripts out,
  tokens out, audio out.

What does not fit: a direct client-to-provider session would move the voice key
to the phone and send audio to a third party. We keep the key on the paired
computer and use Sarvam through the existing authenticated route. Sarvam's
Realtime WebSocket API has true partials and millisecond VAD, but it needs a
live WebSocket bridged through the companion proxy. The first version here uses
short, overlapping REST transcriptions for partials (same provider, same key,
same route) and keeps the WebSocket upgrade as the next step; the state machine
and UI do not change when it lands.

## Verification

- Pure tests: every transition, every timeout, duplicate and stale narration,
  barge-in, reconnect, and “no reply is spoken twice”.
- Server tests: intent composition, unsafe input rejection, text dedupe,
  start/progress/finish/end ordering.
- Real phone: Notepad request, long command, barge-in, silence, Wi-Fi →
  mobile data, Tailscale toggle, background, lock screen, Bluetooth.

The emulator pass (Pixel API 35, host LAN, real paired server) measured:

| Moment | Observed |
|---|---|
| Assistant stream chunk → phone `speech_request` | 3–5 ms |
| `speech_request` → first clip, short answer | 0.85–1.0 s |
| `speech_request` → first clip, first long-story chunk | 1.3 s (one cold run: 20 s, capped at 15 s and covered by the cached acknowledgement) |
| Narration event → phone `speech_request` | 91–200 ms |
| `end` narration → final-answer first clip | 0.85 s |
| Tap barge-in → `INTERRUPTED` → `LISTENING` | 139–194 ms |
| Voice barge-in | speaker route only; Bluetooth/headset use tap (echo cancellation is not reliable there) |
| 30 s of silence | stays `LISTENING`; no `TRANSCRIBING`, no error |
| Background / screen off | stays `LISTENING`; `CallAudioService` foreground with `microphone|mediaPlayback` |
| Airplane mode | `RECONNECTING`; on restore `READY → LISTENING` |
| Long reply (~1.2k chars) | one playback session, next sentence synthesized while the current plays; no ANR |

The emulator's `-no-audio` HAL prevents real acoustic barge-in and real
microphone STT, so the real-phone p50/p95 and Bluetooth/echo-cancellation pass
remain required. The trace (`adb logcat -s SeedsCall`) is the measurement
source; a release build emits the same timestamps, counts and keys, never
transcript text.

```sh
adb logcat -s SeedsCall
```
