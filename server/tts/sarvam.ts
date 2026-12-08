// Sarvam speech keys stay on the harness. The API uses `api-subscription-key`,
// not Bearer auth, and returns base64 audio/JSON rather than a media stream.
import type { Audio, Voice, VerifyResult } from "./elevenlabs.ts";
import {
  SARVAM_DEFAULT_LANGUAGE,
  SARVAM_DEFAULT_VOICE,
  SARVAM_STT_MODEL,
  SARVAM_TTS_MODEL,
  SARVAM_VOICES,
  isSarvamLanguage,
  isSarvamVoice,
  sarvamVoiceLabel,
} from "../../shared/sarvam-voice.ts";

const API = (process.env.OMB_SARVAM_API_URL || "https://api.sarvam.ai").replace(/\/+$/, "");
const MAX_ERROR_LENGTH = 240;

function detailFrom(body: unknown): string {
  if (!body || typeof body !== "object") return "";
  const record = body as Record<string, unknown>;
  const detail = record.detail;
  const error = record.error;
  const message =
    (typeof detail === "string" && detail) ||
    (detail && typeof detail === "object" && typeof (detail as Record<string, unknown>).message === "string"
      ? ((detail as Record<string, unknown>).message as string)
      : "") ||
    (typeof error === "string" && error) ||
    (error && typeof error === "object" && typeof (error as Record<string, unknown>).message === "string"
      ? ((error as Record<string, unknown>).message as string)
      : "") ||
    (typeof record.message === "string" && record.message) ||
    "";
  return message.trim().slice(0, MAX_ERROR_LENGTH);
}

async function bodyOf(res: Response): Promise<unknown> {
  try {
    const text = await res.text();
    if (!text) return null;
    try {
      return JSON.parse(text);
    } catch {
      return { message: text };
    }
  } catch {
    return null;
  }
}

function failure(status: number, action: string, body: unknown): string {
  if (status === 401 || status === 403) return "Sarvam rejected that API key. Check it in Voice settings.";
  if (status === 429) return "Sarvam is rate-limiting this account. Wait a moment and try again.";
  const detail = detailFrom(body);
  return detail ? `${action} failed: ${detail}` : `${action} failed (HTTP ${status}).`;
}

export function listVoices(): Voice[] {
  return SARVAM_VOICES.map((id) => ({ id, label: sarvamVoiceLabel(id) }));
}

export async function verifyKey(key: string): Promise<VerifyResult> {
  try {
    const res = await fetch(`${API}/text-to-speech`, {
      method: "POST",
      redirect: "error",
      headers: { "api-subscription-key": key, "content-type": "application/json" },
      body: JSON.stringify({
        text: "ok",
        language_code: "en-IN",
        model: SARVAM_TTS_MODEL,
        speaker: SARVAM_DEFAULT_VOICE,
        output_audio_codec: "wav",
        speech_sample_rate: 8000,
      }),
      signal: AbortSignal.timeout(20_000),
    });
    if (res.ok) {
      await res.body?.cancel().catch(() => {});
      return { ok: true };
    }
    return { ok: false, message: failure(res.status, "checking that key", await bodyOf(res)) };
  } catch {
    return { ok: false, message: "Couldn't reach Sarvam to check that key — check your connection." };
  }
}

export async function synthesize(
  text: string,
  voiceId: string,
  key: string,
  language: string | undefined,
  signal?: AbortSignal,
): Promise<Audio> {
  const voice = isSarvamVoice(voiceId) ? voiceId : SARVAM_DEFAULT_VOICE;
  const languageCode = isSarvamLanguage(language) ? language : SARVAM_DEFAULT_LANGUAGE;
  let res: Response;
  try {
    res = await fetch(`${API}/text-to-speech`, {
      method: "POST",
      redirect: "error",
      headers: { "api-subscription-key": key, "content-type": "application/json" },
      body: JSON.stringify({
        text,
        language_code: languageCode,
        model: SARVAM_TTS_MODEL,
        speaker: voice,
        output_audio_codec: "wav",
        speech_sample_rate: 24_000,
        enable_preprocessing: true,
      }),
      signal: AbortSignal.any([AbortSignal.timeout(60_000), ...(signal ? [signal] : [])]),
    });
  } catch {
    throw new Error("Couldn't reach Sarvam to generate speech — check your connection.");
  }
  if (!res.ok) throw new Error(failure(res.status, "speaking", await bodyOf(res)));
  const parsed = await res.json().catch(() => null) as { audios?: unknown } | null;
  const encoded = Array.isArray(parsed?.audios) ? parsed.audios[0] : undefined;
  if (typeof encoded !== "string" || !encoded) throw new Error("Sarvam returned no audio.");
  const bytes = Buffer.from(encoded, "base64");
  if (bytes.length < 44 || bytes.toString("ascii", 0, 4) !== "RIFF" || bytes.toString("ascii", 8, 12) !== "WAVE") {
    throw new Error("Sarvam returned an unexpected audio format.");
  }
  return { bytes: new Uint8Array(bytes), mime: "audio/wav" };
}

export async function transcribe(
  audio: Uint8Array,
  mime: string,
  key: string,
  language?: string,
  signal?: AbortSignal,
): Promise<string> {
  const form = new FormData();
  form.append("file", new Blob([audio as Uint8Array<ArrayBuffer>], { type: mime }), "speech.wav");
  form.append("model", SARVAM_STT_MODEL);
  // Codemix keeps spoken numbers as words and leaves English terms such as "VS Code" intact, which the other modes
  // do not: transcribe rewrites numbers as digits, and verbatim drops punctuation and splits initialisms.
  form.append("mode", "codemix");
  form.append("language_code", isSarvamLanguage(language) ? language : "unknown");
  let res: Response;
  try {
    res = await fetch(`${API}/speech-to-text`, {
      method: "POST",
      redirect: "error",
      headers: { "api-subscription-key": key },
      body: form,
      signal: AbortSignal.any([AbortSignal.timeout(60_000), ...(signal ? [signal] : [])]),
    });
  } catch {
    throw new Error("Couldn't reach Sarvam to hear that recording — check your connection.");
  }
  if (!res.ok) throw new Error(failure(res.status, "transcribing", await bodyOf(res)));
  const parsed = await res.json().catch(() => null) as { transcript?: unknown } | null;
  return typeof parsed?.transcript === "string" ? parsed.transcript.trim() : "";
}
