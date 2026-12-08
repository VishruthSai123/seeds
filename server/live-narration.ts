// The assistant's words before a tool call are the call's narration. This keeps
// the last assistant text per thread as it streams, so a tool's activity can
// carry the line at the moment it starts, with no extra model call.
import type { RuntimeEvent } from "../shared/runtime-events.ts";
import { narrationFromAssistantText, type NarrationAction } from "../shared/live-narration.ts";

interface Entry {
  turnId?: string;
  text: string;
  streamed: boolean;
}

const MAX_TEXT = 4_000;
const MAX_THREADS = 200;

export class AssistantNarrationTracker {
  private readonly byThread = new Map<string, Entry>();

  note(event: RuntimeEvent): void {
    const threadId = event.threadId;
    if (!threadId) return;
    if (event.type === "turn.started") {
      this.put(threadId, { turnId: event.turnId, text: "", streamed: false });
      return;
    }
    if (event.type === "turn.completed") {
      this.byThread.delete(threadId);
      return;
    }
    if (event.type === "content.delta" && event.streamKind === "assistant_text") {
      const entry = this.byThread.get(threadId);
      if (!entry) return;
      entry.text = `${entry.text}${event.delta}`.slice(-MAX_TEXT);
      entry.streamed = true;
      return;
    }
    if (event.type === "item.completed" && event.itemType === "assistant_text" && event.text) {
      const entry = this.byThread.get(threadId);
      // The completed item is authoritative: providers that stream deltas also
      // send the whole text once, and a provider with no deltas sends only this.
      if (!entry) this.put(threadId, { turnId: event.turnId, text: event.text.slice(-MAX_TEXT), streamed: false });
      else if (!entry.streamed || event.text.length > entry.text.length) entry.text = event.text.slice(-MAX_TEXT);
    }
  }

  /** The narration for a tool starting now, or null when the assistant did not say what it is doing. */
  forTool(threadId: string, turnId: string | undefined, action: NarrationAction): string | null {
    const entry = this.byThread.get(threadId);
    if (!entry) return null;
    if (entry.turnId !== undefined && turnId !== undefined && entry.turnId !== turnId) return null;
    const narration = narrationFromAssistantText(entry.text, action);
    // One assistant sentence narrates one action: a second tool with no new
    // words from the model stays silent instead of repeating the last line.
    if (narration) entry.text = "";
    return narration;
  }

  private put(threadId: string, entry: Entry): void {
    this.byThread.delete(threadId);
    this.byThread.set(threadId, entry);
    if (this.byThread.size > MAX_THREADS) this.byThread.delete(this.byThread.keys().next().value!);
  }
}
