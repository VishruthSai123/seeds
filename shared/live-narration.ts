// The call's narration is the model's own words, not a phrase table: the last
// sentence the assistant wrote before a tool call, kept only when it names what
// that tool works on. A sentence that reports a result is never narration.
import type { WireTool } from "../packages/phone-protocol/src/wire-tool.ts";
import { redactSecretsInText } from "./redact.ts";

export interface NarrationAction {
  name?: string;
  step?: { activity?: string; target?: string; detail?: string };
  summary?: string;
}

const RESULT = /\b(?:done|finished|completed|succeeded|failed|opened|created|sent|found|here(?:'s| is)|all set|i(?:'ve| have)|(?:has|have)\s+been)\b/i;
const UNSAFE = /(?:https?:\/\/|\b(?:bash|shell|mcp__|json)\b|```|[{}\];]|\$[A-Za-z_])/i;
const FIRST_PERSON = /^(?:i(?:'ll|’ll| will| am|’m|'m| need to| want to| can)|let me|first,? i(?:'ll|’ll| will)|opening|checking|reading|writing|running|searching|looking|clicking|opening|using|working)\b/i;

const ACTIVITY_WORDS: Record<string, RegExp> = {
  command: /\b(?:run|running|execute|open|opening|start|starting|launch|launching|install|installing|build|building|test|testing|deploy|deploying|check|checking|restart|restarting|stop|stopping|bring|bringing|put|putting|type|typing|write|writing|add|adding|save|saving|create|creating|make|making|edit|editing|use|using|set|setting|close|closing|list|listing|find|finding|read|reading|inspect|inspecting|review|reviewing|look|looking|browse|browsing|scan|scanning|search|searching)\b/i,
  read: /\b(?:read|reading|open|opening|check|checking|look|looking|review|reviewing|inspect|inspecting|scan|scanning)\b/i,
  write: /\b(?:write|writing|edit|editing|update|updating|create|creating|save|saving|change|changing|fix|fixing|add|adding|put|putting|make|making)\b/i,
  edit: /\b(?:write|writing|edit|editing|update|updating|create|creating|save|saving|change|changing|fix|fixing|add|adding|put|putting|make|making)\b/i,
  web: /\b(?:search|searching|look|looking|find|finding|check|checking|read|reading|fetch|fetching|browse|browsing)\b/i,
  fetch: /\b(?:search|searching|look|looking|find|finding|check|checking|read|reading|fetch|fetching|browse|browsing)\b/i,
  search: /\b(?:search|searching|look|looking|find|finding)\b/i,
  click: /\b(?:click|clicking|open|opening|press|pressing|type|typing|scroll|scrolling|use|using|look|looking|take|taking)\b/i,
  computer: /\b(?:click|clicking|open|opening|press|pressing|type|typing|scroll|scrolling|use|using|look|looking|take|taking)\b/i,
  screen: /\b(?:click|clicking|open|opening|press|pressing|type|typing|scroll|scrolling|use|using|look|looking|take|taking)\b/i,
  tool: /\b(?:work|working|handle|handling|check|checking|use|using|try|trying|open|opening|read|reading|write|writing|find|finding|search|searching|look|looking|click|clicking|type|typing|run|running|start|starting|launch|launching)\b/i,
};

/** Tools whose event has no `step` still name their kind in the tool itself. */
function activityForTool(name: string | undefined): keyof typeof ACTIVITY_WORDS {
  const value = (name ?? "").toLowerCase();
  if (/execute|bash|shell|terminal|command|run|process/.test(value)) return "command";
  if (/read|view/.test(value)) return "read";
  if (/write|edit|patch|replace/.test(value)) return "write";
  if (/web|search|fetch|browse/.test(value)) return "web";
  if (/click|computer|screen|type|scroll/.test(value)) return "computer";
  return "tool";
}

/** Words from a call's target, leaving out the file extension and words too common to identify it. */
function targetWords(target: string | undefined): string[] {
  if (!target) return [];
  return target
    .replace(/\.[A-Za-z0-9]{1,8}$/, "")
    .split(/[^A-Za-z0-9]+/)
    .map((word) => word.trim().toLowerCase())
    .filter((word) => word.length >= 3 && !["the", "and", "for", "with", "from", "this", "that", "file", "command", "tool"].includes(word))
    .slice(0, 8);
}

function sentences(text: string): string[] {
  return text
    .replace(/\r\n?/g, "\n")
    .split(/\n+|(?<=[.!?])\s+(?=[A-Z0-9"“'])/)
    .map((line) => line.replace(/^[\s>*#\-–—•\d.)]+/, "").replace(/^["“'‘]+|["”'’]+$/g, "").replace(/\*\*/g, "").trim())
    .filter(Boolean);
}

/** The one short line a call may say for this action, from the assistant's own words before the tool. */
export function narrationFromAssistantText(text: string, action: NarrationAction): string | null {
  if (!text.trim()) return null;
  const safeText = redactSecretsInText(text);
  const target = targetWords(action.step?.target);
  const words = ACTIVITY_WORDS[action.step?.activity ?? activityForTool(action.name)];
  const candidates: Array<{ line: string; score: number; index: number }> = [];
  const all = sentences(safeText).slice(-8);
  for (const [index, line] of all.entries()) {
    if (line.length < 8 || line.length > 160) continue;
    if (RESULT.test(line) || UNSAFE.test(line)) continue;
    const lower = line.toLowerCase();
    const targetScore = target.some((word) => lower.includes(word)) ? 3 : 0;
    const activityScore = words?.test(line) ? 2 : 0;
    const intentScore = FIRST_PERSON.test(line) ? 1 : 0;
    if (intentScore === 0 || targetScore + activityScore < 2) continue;
    candidates.push({ line, score: targetScore + activityScore + intentScore + (index === all.length - 1 ? 1 : 0), index });
  }
  const best = candidates.sort((a, b) => b.score - a.score || b.index - a.index)[0];
  if (!best) return null;
  const line = best.line.replace(/\s+/g, " ").trim();
  return /[.!?]$/.test(line) ? line : `${line}.`;
}

/** One narration per tool call: the same call patched twice keeps the same key. */
export function narrationKey(tool: Pick<WireTool, "name" | "itemId" | "narration" | "step">): string {
  return tool.itemId ?? `${tool.name}|${tool.step?.activity ?? ""}|${tool.step?.target ?? ""}|${tool.narration ?? ""}`;
}
