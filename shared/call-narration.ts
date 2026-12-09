// A call's narration is the assistant's own pre-tool sentence when it has one.
// When it does not, a short line grounded in the tool's real activity is the
// fallback: no model call, no raw output, no phrase loop. The state machine is
// pure so the server can schedule it and the tests can use virtual time.
import type { NarrationAction } from "./live-narration.ts";
import { redactSecretsInText } from "./redact.ts";

export type CallNarrationPhase = "start" | "progress" | "end";

export interface CallNarrationEvent {
  kind: "call.narration";
  threadId: string;
  botId?: string;
  phase: CallNarrationPhase;
  text: string;
  /** end > start > progress */
  priority: number;
  seq: number;
  key: string;
  at: number;
  expiresAt: number;
  /** The terminal activity or answer this event belongs to, when known. */
  messageId?: string;
}

export interface CallActivity {
  threadId: string;
  botId?: string;
  at: number;
  name?: string;
  step?: NarrationAction["step"];
  /** The assistant's own pre-tool sentence, already extracted by the tracker. */
  narration?: string | null;
  itemId?: string;
  messageId?: string;
}

/** At most one progress line per this interval. */
export const PROGRESS_INTERVAL_MS = 12_000;
/** A tool event older than this is no longer the call's present tense. */
export const PROGRESS_STALE_MS = 20_000;
export const PROGRESS_TTL_MS = 20_000;
export const START_TTL_MS = 30_000;
export const END_TTL_MS = 60_000;
export const CALL_NARRATION_PRIORITY = { progress: 50, start: 100, end: 200 } as const;

const UNSAFE = /(?:https?:\/\/|\b(?:bash|shell|mcp__|json|curl|wget|npm|pnpm|git|sudo|rm|cd|ls|cat|grep|python|node)\b|```|[{}\[\];]|\$[A-Za-z_])/i;
const RESULT = /\b(?:done|finished|completed|succeeded|failed|opened|created|sent|found|here(?:'s| is)|all set|i(?:'ve| have)|(?:has|have)\s+been)\b/i;
const ACTIVITY_VERB: Record<string, string> = {
  command: "Running",
  read: "Reading",
  write: "Writing",
  edit: "Writing",
  web: "Checking",
  fetch: "Checking",
  search: "Searching for",
  click: "Using the computer",
  computer: "Using the computer",
  screen: "Using the computer",
  tool: "Working on",
};

function activityForTool(name: string | undefined): string {
  const value = (name ?? "").toLowerCase();
  if (/execute|bash|shell|terminal|command|run|process/.test(value)) return "command";
  if (/read|view/.test(value)) return "read";
  if (/write|edit|patch|replace/.test(value)) return "write";
  if (/web|search|fetch|browse/.test(value)) return "search";
  if (/click|computer|screen|type|scroll/.test(value)) return "computer";
  return "tool";
}

/** A target is usable only when it reads as a short noun, never a path, flag, URL or command. */
function safeTarget(raw: string | undefined): string | null {
  if (!raw) return null;
  const cleaned = raw
    .replace(/\.[A-Za-z0-9]{1,8}$/, "")
    .replace(/[_-]+/g, " ")
    .replace(/\s+/g, " ")
    .trim();
  if (!cleaned || cleaned.length > 40) return null;
  if (!/^[A-Za-z][A-Za-z0-9 ]*$/.test(cleaned)) return null;
  if (/(?:^|\s)(?:bash|shell|sh|cmd|powershell|node|npm|pnpm|git|curl|wget|sudo|rm|cd|ls|cat|grep|python)(?:\s|$)/i.test(cleaned)) return null;
  return cleaned.split(" ").filter(Boolean).slice(0, 4).join(" ");
}

function withPeriod(text: string): string {
  return /[.!?]$/.test(text) ? text : `${text}.`;
}

/** The assistant's own sentence, safe to read. Null for a result, a command, a URL, JSON or a secret. */
export function cleanCallNarration(value: string | null | undefined): string | null {
  if (typeof value !== "string") return null;
  const safe = redactSecretsInText(value).replace(/\s+/g, " ").trim();
  if (safe.length < 6 || safe.length > 160) return null;
  if (UNSAFE.test(safe) || RESULT.test(safe)) return null;
  return withPeriod(safe);
}

/** A short line that names what the tool is actually doing, from its own activity and target. */
export function groundedCallNarration(input: Pick<CallActivity, "name" | "step">): string | null {
  const activity = input.step?.activity ?? activityForTool(input.name);
  const verb = ACTIVITY_VERB[activity] ?? ACTIVITY_VERB.tool;
  const target = safeTarget(input.step?.target);
  const noun = target
    ?? (activity === "command" ? "a command" : activity === "search" ? "the web" : activity === "tool" ? "the task" : "a file");
  const line = `${verb} ${noun}`;
  return UNSAFE.test(line) ? null : withPeriod(line);
}

interface Pending {
  text: string;
  key: string;
  at: number;
  messageId?: string;
}

export class CallNarrationState {
  private readonly threadId: string;
  private readonly botId?: string;
  private seq = 0;
  private started = false;
  private ended = false;
  private lastProgressAt = 0;
  private lastKey: string | null = null;
  private pending: Pending | null = null;

  constructor(threadId: string, botId?: string) {
    this.threadId = threadId;
    this.botId = botId;
  }

  /** The first activity starts the call's spoken narration; later ones become a coalesced candidate. */
  activity(input: Omit<CallActivity, "threadId" | "botId">): CallNarrationEvent | null {
    if (this.ended) return null;
    const text = cleanCallNarration(input.narration) ?? groundedCallNarration(input);
    if (!text) return null;
    const key = input.itemId ?? `${input.name ?? "tool"}|${input.step?.activity ?? ""}|${input.step?.target ?? ""}`;
    if (key === this.lastKey) return null;
    this.pending = { text, key, at: input.at, messageId: input.messageId };
    if (!this.started) {
      this.started = true;
      this.lastProgressAt = input.at;
      this.lastKey = key;
      return this.event("start", text, key, input.at, input.messageId, CALL_NARRATION_PRIORITY.start, START_TTL_MS);
    }
    return null;
  }

  /** Emit the latest not-yet-spoken candidate only when it is new, recent and the interval elapsed. */
  tick(now: number): CallNarrationEvent | null {
    if (this.ended || !this.pending) return null;
    if (now - this.lastProgressAt < PROGRESS_INTERVAL_MS) return null;
    if (now - this.pending.at > PROGRESS_STALE_MS) {
      this.pending = null;
      return null;
    }
    if (this.pending.key === this.lastKey) {
      this.pending = null;
      return null;
    }
    const pending = this.pending;
    this.pending = null;
    this.lastKey = pending.key;
    this.lastProgressAt = now;
    return this.event("progress", pending.text, pending.key, pending.at, pending.messageId, CALL_NARRATION_PRIORITY.progress, PROGRESS_TTL_MS);
  }

  /**
   * The final answer's marker. Text is empty on purpose: the terminal answer
   * message is spoken once by the existing answer path, and this event cancels
   * every pending progress line without racing it.
   */
  end(at: number, messageId?: string): CallNarrationEvent {
    this.ended = true;
    this.pending = null;
    return this.event("end", "", `end:${messageId ?? ++this.seq}`, at, messageId, CALL_NARRATION_PRIORITY.end, END_TTL_MS);
  }

  /** A card opened: keep the state, but do not let an older activity surface after it. */
  pause(): void {
    this.pending = null;
  }

  private event(
    phase: CallNarrationPhase,
    text: string,
    key: string,
    at: number,
    messageId: string | undefined,
    priority: number,
    ttl: number,
  ): CallNarrationEvent {
    return {
      kind: "call.narration",
      threadId: this.threadId,
      ...(this.botId ? { botId: this.botId } : {}),
      phase,
      text,
      priority,
      seq: ++this.seq,
      key,
      at,
      expiresAt: at + ttl,
      ...(messageId ? { messageId } : {}),
    };
  }
}
