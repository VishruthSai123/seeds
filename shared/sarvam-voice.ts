// Sarvam speech (Bulbul TTS and Saaras STT) is the voice layer; the bot's own
// model still thinks. Shared by the harness and the settings UI so a speaker
// cannot drift from the one the API accepts.
export const SARVAM_TTS_MODEL = "bulbul:v3";
export const SARVAM_STT_MODEL = "saaras:v4";
export const SARVAM_DEFAULT_LANGUAGE = "en-IN";
export const SARVAM_DEFAULT_VOICE = "shubh";

export const SARVAM_LANGUAGES = [
  { code: "en-IN", label: "English (India)" },
  { code: "hi-IN", label: "Hindi" },
  { code: "bn-IN", label: "Bengali" },
  { code: "ta-IN", label: "Tamil" },
  { code: "te-IN", label: "Telugu" },
  { code: "kn-IN", label: "Kannada" },
  { code: "ml-IN", label: "Malayalam" },
  { code: "mr-IN", label: "Marathi" },
  { code: "gu-IN", label: "Gujarati" },
  { code: "pa-IN", label: "Punjabi" },
  { code: "od-IN", label: "Odia" },
] as const;

export type SarvamLanguage = (typeof SARVAM_LANGUAGES)[number]["code"];
export const SARVAM_LANGUAGE_CODES = SARVAM_LANGUAGES.map((language) => language.code) as [
  SarvamLanguage,
  ...SarvamLanguage[],
];

/** bulbul:v3's documented speaker names. v4 persona IDs are intentionally not guessed. */
export const SARVAM_VOICES = [
  "shubh", "aditya", "ritu", "priya", "neha", "rahul", "pooja", "rohan", "simran",
  "kavya", "amit", "dev", "ishita", "shreya", "ratan", "varun", "manan", "sumit",
  "roopa", "kabir", "aayan", "ashutosh", "advait", "anand", "tanya", "tarun", "sunny",
  "mani", "gokul", "vijay", "shruti", "suhani", "mohit", "kavitha", "rehan", "soham",
  "rupali",
] as const;

export type SarvamVoice = (typeof SARVAM_VOICES)[number];

export function isSarvamVoice(value: string | undefined): value is SarvamVoice {
  return value !== undefined && (SARVAM_VOICES as readonly string[]).includes(value);
}

export function isSarvamLanguage(value: string | undefined): value is SarvamLanguage {
  return value !== undefined && (SARVAM_LANGUAGE_CODES as readonly string[]).includes(value);
}

export function sarvamVoiceLabel(voice: string): string {
  return voice.charAt(0).toUpperCase() + voice.slice(1);
}
