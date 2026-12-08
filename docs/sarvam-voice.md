# Sarvam voice

Seeds can use Sarvam for the speech half of a conversation:

- **Speak:** Bulbul `bulbul:v3` text-to-speech, with Sarvam's Indian-English and
  Indic voices.
- **Listen:** Saaras `saaras:v4` speech-to-text for Take turns / dictation on
  Windows and Linux.

The bot's brain is still the model selected in the model picker (Claude, Codex,
OpenCode, etc.). Sarvam does not replace the agent or its tools. This is the
right shape for Seeds: the harness owns the agent turn and only asks
Sarvam to turn text into audio or audio into text.

## Setup

1. Create a Sarvam API key at https://dashboard.sarvam.ai.
2. Open a bot → **Voice** → choose **Sarvam**.
3. Paste the key into **Sarvam API key** and press **Save**.
4. Choose the **Sarvam language** (English India, Hindi, Bengali, Tamil,
   Telugu, Kannada, Malayalam, Marathi, Gujarati, Punjabi or Odia).
5. Pick a Bulbul v3 speaker from the voice list and press **Try**.
6. Turn on **Read replies** for spoken messages, or open **Call** for the
   take-turns voice loop.

Environment alternative, useful for a server:

```powershell
$env:OMB_SARVAM_API_KEY = "..."
```

The key stays on the harness and is never sent to the renderer. The same key
covers TTS and STT while Sarvam is the selected voice provider.

## API contract used

- `POST https://api.sarvam.ai/text-to-speech`
  - `api-subscription-key` header
  - JSON with `text`, `language_code`, `model: "bulbul:v3"`, `speaker`,
    `output_audio_codec: "wav"`, `speech_sample_rate: 24000`
  - response `audios[0]` is base64 WAV
- `POST https://api.sarvam.ai/speech-to-text`
  - `api-subscription-key` header
  - multipart `file`, `model: "saaras:v4"`, `mode: "transcribe"`,
    `language_code` (`unknown` when the person has not chosen one)
  - response `transcript`

The harness verifies a newly saved key with a tiny TTS request before accepting
it.

## Limits and boundaries

- TTS text is capped at 2,500 characters by Sarvam; Seeds sends one
  utterance block at a time and already caps a spoken block at 500 characters.
- The Sarvam REST speech-to-text endpoint handles clips up to 30 seconds. The
  app's Take-turns clips are short; longer recordings need Sarvam's Batch API.
- Only Bulbul v3 short-name speakers are offered here. Bulbul v4 Flash personas
  use a different speaker namespace; they are not guessed or mixed.
- Sarvam's **Voice Agents** WebSocket conversation API is a different product:
  it runs its own agent, needs a Sarvam `app_id`, organization and workspace,
  and replaces the brain. That is not enabled here. Ask for that integration
  only if you want Sarvam's agent runtime instead of Seeds' agents.

## Troubleshooting

| Message | Meaning |
| --- | --- |
| `Sarvam rejected that API key` | Wrong/expired key, or the key lacks speech access. |
| `Sarvam is rate-limiting this account` | Quota/rate limit; wait or check the Sarvam plan. |
| `Sarvam returned no audio` | The API accepted the request but returned no `audios[0]`. |
| Hearing says “Add a Sarvam API key” | Select Sarvam as the voice provider and save its key first. |
| Spoken reply works, listening does not | The clip may be over 30 seconds or not WAV; use a shorter Take-turns clip. |
