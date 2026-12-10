// A call's narration is the assistant's own pre-tool sentence when it has one.
// When it does not, the person's request and the tool's real activity compose a
// line: no model call, no raw command, no phrase loop. The state machine is pure
// so the server can schedule it and the tests can use virtual time.
import type { NarrationAction } from "./live-narration.ts";
import { redactSecretsInText } from "./redact.ts";

export type CallNarrationPhase = "start" | "progress" | "end";

export interface CallNarrationEvent {
  kind: "call.narration";
  threadId: string;
  botId?: string;
  phase: CallNarrationPhase;
  text: string;
  /** end > start > finish > progress */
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
  /** The person's request that started this turn, redacted here before use. */
  intent?: string;
  itemId?: string;
  messageId?: string;
}

/** At most one progress line per this interval. */
export const PROGRESS_INTERVAL_MS = 12_000;
/** A tool event older than this is no longer the call's present tense. */
export const PROGRESS_STALE_MS = 20_000;
export const PROGRESS_TTL_MS = 20_000;
export const START_TTL_MS = 30_000;
export const FINISH_TTL_MS = 15_000;
export const END_TTL_MS = 60_000;
/** A finish that would land on top of a just-spoken line waits for the answer instead. */
const FINISH_QUIET_MS = 3_000;
const FINISH_DELAY_MS = 800;

export const CALL_NARRATION_PRIORITY = { progress: 50, finish: 75, start: 100, end: 200 } as const;

const UNSAFE = /(?:https?:\/\/|www\.|\b(?:bash|shell|mcp__|json|curl|wget|npm|pnpm|git|sudo|rm|cd|ls|cat|grep|python|node)\b|```|[{}\[\];]|\$[A-Za-z_])/i;
const RESULT = /\b(?:done|finished|completed|succeeded|failed|opened|created|sent|found|here(?:'s| is)|all set|i(?:'ve| have)|(?:has|have)\s+been)\b/i;

const LEADING_POLITENESS = /^(?:(?:hey|hi|ok|okay|please|scout|maus|bot)\b[\s,!.]+|(?:can|could|would|will)\s+you\s+(?:please\s+)?|i\s+(?:want|need|would\s+like)\s+you\s+to\s+|let's\s+|lets\s+)+/i;
const TRAILING_POLITENESS = /(?:[\s,]+(?:please|for\s+me|now|thanks|thank\s+you))+[.!?]*$/i;

/** One imperative from the person's request, with the object they named. */
export interface CallIntent {
  /** The base verb, lowercase. */
  verb: string;
  /** A short noun phrase safe to read, at most six words. */
  object: string;
}

const VERBS: Record<string, { gerund: string; activity?: string }> = {
  open: { gerund: "Opening", activity: "computer" },
  launch: { gerund: "Launching", activity: "computer" },
  start: { gerund: "Starting" },
  close: { gerund: "Closing", activity: "computer" },
  check: { gerund: "Checking" },
  read: { gerund: "Reading", activity: "read" },
  find: { gerund: "Finding", activity: "search" },
  search: { gerund: "Searching for", activity: "search" },
  look: { gerund: "Looking at" },
  create: { gerund: "Creating", activity: "write" },
  make: { gerund: "Making", activity: "write" },
  write: { gerund: "Writing", activity: "write" },
  edit: { gerund: "Editing", activity: "write" },
  update: { gerund: "Updating", activity: "write" },
  change: { gerund: "Changing", activity: "write" },
  fix: { gerund: "Fixing", activity: "write" },
  run: { gerund: "Running", activity: "command" },
  build: { gerund: "Building", activity: "command" },
  test: { gerund: "Testing", activity: "command" },
  deploy: { gerund: "Deploying", activity: "command" },
  send: { gerund: "Sending" },
  email: { gerund: "Emailing" },
  message: { gerund: "Messaging" },
  summarise: { gerund: "Summarising", activity: "read" },
  summarize: { gerund: "Summarizing", activity: "read" },
  download: { gerund: "Downloading" },
  install: { gerund: "Installing", activity: "command" },
  clean: { gerund: "Cleaning", activity: "write" },
  organize: { gerund: "Organizing", activity: "write" },
  organise: { gerund: "Organising", activity: "write" },
  list: { gerund: "Listing", activity: "read" },
  show: { gerund: "Showing" },
  tell: { gerund: "Checking" },
  help: { gerund: "Helping with" },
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
function safeNoun(raw: string | undefined): string | null {
  if (!raw) return null;
  const cleaned = raw
    .replace(/\.[A-Za-z0-9]{1,8}$/, "")
    .replace(/[_-]+/g, " ")
    .replace(/\s+/g, " ")
    .trim();
  if (!cleaned || cleaned.length > 40) return null;
  if (!/^[A-Za-z][A-Za-z0-9 '&. ]*$/.test(cleaned)) return null;
  if (UNSAFE.test(cleaned)) return null;
  if (/(?:^|\s)(?:bash|shell|sh|cmd|powershell|node|npm|pnpm|git|curl|wget|sudo|rm|cd|ls|cat|grep|python|json)\b/i.test(cleaned)) return null;
  if (/(?:^|\s)-\w/.test(cleaned)) return null;
  const words = cleaned.split(/\s+/).filter(Boolean);
  if (!words.length || words.length > 6) return null;
  return words.join(" ");
}

function capitalise(text: string): string {
  return text.length ? text[0]!.toUpperCase() + text.slice(1) : text;
}

/**
 * Read one imperative from a request. The object is rejected when it is a
 * command, a path, a URL, JSON, or a secret: words that may be shown in a
 * status line are not automatically safe to say aloud.
 */
export function callIntent(raw: string | undefined): CallIntent | null {
  if (typeof raw !== "string" || !raw.trim()) return null;
  const safe = redactSecretsInText(raw).replace(/\s+/g, " ").trim().slice(0, 240);
  if (!safe) return null;
  const withoutLead = safe.replace(LEADING_POLITENESS, "").trim();
  const first = /^([A-Za-z]+)\b(.*)$/.exec(withoutLead);
  if (!first) return null;
  const verb = first[1]!.toLowerCase();
  if (!VERBS[verb]) return null;
  const object = first[2]!
    .replace(TRAILING_POLITENESS, "")
    .split(/\s+(?:and|then)\s+|[,;]/i)[0]!
    .replace(/^[\s,:-]+/, "")
    .trim();
  const noun = safeNoun(object);
  if (!noun) return null;
  if (UNSAFE.test(noun)) return null;
  return { verb, object: noun.split(" ").length === 1 ? capitalise(noun) : noun };
}

function plural(subject: string): boolean {
  const last = subject.split(/\s+/).pop()?.toLowerCase() ?? "";
  return last.endsWith("s") && !last.endsWith("ss") && !last.endsWith("us");
}

function stillRunning(subject: string): string {
  const isPlural = plural(subject);
  return `${capitalise(subject)} ${isPlural ? "are" : "is"} still running; I'll tell you when ${isPlural ? "they return" : "it returns"}.`;
}

function startLine(intent: CallIntent, activity: string): string {
  const verb = intent.verb;
  const object = intent.object;
  const gerund = VERBS[verb]!.gerund;
  if (activity === "command") {
    return `${gerund} ${object} now.`;
  }
  if (activity === "read") {
    return verb === "check" || verb === "look" ? `Checking ${object} now.` : `Reading ${object} now.`;
  }
  if (activity === "search") {
    const target = object.replace(/^for\s+/i, "");
    return `Searching for ${target} now.`;
  }
  if (activity === "write" || activity === "edit") {
    return `Working on ${object} now.`;
  }
  if (activity === "computer") {
    if (verb === "open" || verb === "launch" || verb === "close") return `${gerund} ${object} now.`;
    return `Using the computer to ${verb} ${object} now.`;
  }
  return `Working on ${object} now.`;
}

function progressLine(intent: CallIntent, activity: string, elapsedMs: number): string {
  if (elapsedMs < 10_000) return startLine(intent, activity);
  if (activity === "command") return stillRunning(intent.object);
  return `Still working on ${intent.object}; I'll tell you when that's done.`;
}

/** The last-resort line, used only when no safe request or target exists. */
function plainLine(activity: string, target: string | null, phase: "start" | "progress"): string {
  if (phase === "progress") {
    if (activity === "command") return "That's still running; I'll tell you when it returns.";
    if (activity === "read") return "Still reading that; I'll tell you when I have it.";
    if (activity === "write" || activity === "edit") return "Still making that change; I'll tell you when it's in.";
    return "Still on that; I'll tell you when there's something to say.";
  }
  if (target) {
    if (activity === "read") return `Checking ${target} now.`;
    if (activity === "search") return `Searching for ${target} now.`;
    if (activity === "write" || activity === "edit") return `Working on ${target} now.`;
    if (activity === "computer") return `Using the computer for ${target} now.`;
    return `Working on ${target} now.`;
  }
  if (activity === "command") return "Running that now.";
  if (activity === "read") return "Checking that file now.";
  if (activity === "search") return "Checking that now.";
  if (activity === "write" || activity === "edit") return "Making that change now.";
  if (activity === "computer") return "Using the computer now.";
  return "Working on that now.";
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

/** A short line that names what the tool is actually doing, from the request, activity and target. */
export function groundedCallNarration(input: Pick<CallActivity, "name" | "step" | "intent"> & {
  phase?: "start" | "progress";
  elapsedMs?: number;
}): string | null {
  const activity = input.step?.activity ?? activityForTool(input.name);
  const intent = callIntent(input.intent);
  if (intent) {
    const line = input.phase === "progress"
      ? progressLine(intent, activity, input.elapsedMs ?? 0)
      : startLine(intent, activity);
    return UNSAFE.test(line) ? null : withPeriod(line);
  }
  const target = safeNoun(input.step?.target);
  const line = plainLine(activity, target, input.phase ?? "start");
  return UNSAFE.test(line) ? null : withPeriod(line);
}

interface Pending {
  text: string;
  key: string;
  at: number;
  messageId?: string;
  /** Recompose a later progress line from the same request and activity. */
  intent?: CallIntent;
  activity: string;
  target: string | null;
  fromAssistant: boolean;
}

interface Finish {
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
  private startedAt = 0;
  private lastProgressAt = 0;
  private lastKey: string | null = null;
  private pending: Pending | null = null;
  private pendingFinish: Finish | null = null;
  private readonly recent: string[] = [];

  constructor(threadId: string, botId?: string) {
    this.threadId = threadId;
    this.botId = botId;
  }

  /** The first activity starts the call's spoken narration; later ones become a coalesced candidate. */
  activity(input: Omit<CallActivity, "threadId" | "botId">): CallNarrationEvent | null {
    if (this.ended) return null;
    const own = cleanCallNarration(input.narration);
    const text = own ?? groundedCallNarration(input);
    if (!text) return null;
    if (this.recent.includes(normalise(text))) return null;
    const key = input.itemId ?? `${input.name ?? "tool"}|${input.step?.activity ?? ""}|${input.step?.target ?? ""}`;
    if (key === this.lastKey) return null;
    const activity = input.step?.activity ?? activityForTool(input.name);
    this.pending = {
      text,
      key,
      at: input.at,
      messageId: input.messageId,
      intent: callIntent(input.intent) ?? undefined,
      activity,
      target: safeNoun(input.step?.target),
      fromAssistant: own !== null,
    };
    if (!this.started) {
      this.started = true;
      this.startedAt = input.at;
      this.lastProgressAt = input.at;
      this.lastKey = key;
      this.remember(text);
      return this.event("start", text, key, input.at, input.messageId, CALL_NARRATION_PRIORITY.start, START_TTL_MS);
    }
    return null;
  }

  /** Emit the latest not-yet-spoken candidate only when it is new, recent and the interval elapsed. */
  tick(now: number): CallNarrationEvent | null {
    if (this.ended) return null;
    if (this.pendingFinish) {
      const finish = this.pendingFinish;
      if (now - finish.at > 8_000) {
        this.pendingFinish = null;
      } else if (now - finish.at >= FINISH_DELAY_MS) {
        this.pendingFinish = null;
        if (now - this.lastProgressAt < FINISH_QUIET_MS) return null;
        if (this.recent.includes(normalise(finish.text))) return null;
        this.lastKey = finish.key;
        this.lastProgressAt = now;
        this.remember(finish.text);
        return this.event("progress", finish.text, finish.key, finish.at, finish.messageId, CALL_NARRATION_PRIORITY.finish, FINISH_TTL_MS);
      }
    }
    if (!this.pending) return null;
    if (now - this.lastProgressAt < PROGRESS_INTERVAL_MS) return null;
    if (now - this.pending.at > PROGRESS_STALE_MS) {
      this.pending = null;
      return null;
    }
    if (this.pending.key === this.lastKey || this.recent.includes(normalise(this.pending.text))) {
      this.pending = null;
      return null;
    }
    const pending = this.pending;
    this.pending = null;
    this.lastKey = pending.key;
    this.lastProgressAt = now;
    const text = pending.fromAssistant
      ? pending.text
      : pending.intent
        ? progressLine(pending.intent, pending.activity, now - this.startedAt)
        : plainLine(pending.activity, pending.target, "progress");
    if (this.recent.includes(normalise(text))) return null;
    this.remember(text);
    return this.event("progress", text, pending.key, pending.at, pending.messageId, CALL_NARRATION_PRIORITY.progress, PROGRESS_TTL_MS);
  }

  /**
   * A tool completed. Held briefly so a terminal answer arriving now cancels it;
   * the line reports the step, never the person's task.
   */
  finished(input: { at: number; ok?: boolean; itemId?: string; messageId?: string }): void {
    if (this.ended || !this.started) return;
    if (input.at - this.startedAt < 6_000) return;
    const text = input.ok === false
      ? "That step hit a problem; I'm looking at what happened."
      : "That step is finished; I'm checking what came back.";
    this.pendingFinish = {
      text,
      key: `finish:${input.itemId ?? input.at}`,
      at: input.at,
      messageId: input.messageId,
    };
  }

  /**
   * The final answer's marker. Text is empty on purpose: the terminal answer
   * message is spoken once by the existing answer path, and this event cancels
   * every pending progress line without racing it.
   */
  end(at: number, messageId?: string): CallNarrationEvent {
    this.ended = true;
    this.pending = null;
    this.pendingFinish = null;
    return this.event("end", "", `end:${messageId ?? ++this.seq}`, at, messageId, CALL_NARRATION_PRIORITY.end, END_TTL_MS);
  }

  /** A card opened: keep the state, but do not let an older activity surface after it. */
  pause(): void {
    this.pending = null;
    this.pendingFinish = null;
  }

  private remember(text: string): void {
    this.recent.push(normalise(text));
    if (this.recent.length > 4) this.recent.shift();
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

function normalise(text: string): string {
  return text.toLowerCase().replace(/[^a-z0-9]+/g, " ").trim();
}
