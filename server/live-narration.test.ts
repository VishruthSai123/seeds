import { describe, expect, it } from "vitest";

import type { RuntimeEvent } from "../shared/runtime-events.ts";
import { AssistantNarrationTracker } from "./live-narration.ts";

const turnStarted = (threadId: string, turnId: string): RuntimeEvent =>
  ({ type: "turn.started", threadId, turnId }) as RuntimeEvent;
const delta = (threadId: string, turnId: string, text: string): RuntimeEvent =>
  ({ type: "content.delta", threadId, turnId, streamKind: "assistant_text", delta: text }) as RuntimeEvent;
const completed = (threadId: string, turnId: string, text: string): RuntimeEvent =>
  ({ type: "item.completed", threadId, turnId, itemType: "assistant_text", text }) as RuntimeEvent;

const action = { name: "Bash", step: { activity: "command", target: "notepad.exe" } };

describe("AssistantNarrationTracker", () => {
  it("has the line ready the moment the tool starts", () => {
    const tracker = new AssistantNarrationTracker();
    tracker.note(turnStarted("t1", "turn-1"));
    tracker.note(delta("t1", "turn-1", "I'll open "));
    tracker.note(delta("t1", "turn-1", "Notepad for you."));
    expect(tracker.forTool("t1", "turn-1", action)).toBe("I'll open Notepad for you.");
  });

  it("uses a completed assistant item when the provider sends no deltas", () => {
    const tracker = new AssistantNarrationTracker();
    tracker.note(turnStarted("t1", "turn-1"));
    tracker.note(completed("t1", "turn-1", "I'll open Notepad now."));
    expect(tracker.forTool("t1", "turn-1", action)).toBe("I'll open Notepad now.");
  });

  it("narrates a computer-use execute action even though its event has no step", () => {
    const tracker = new AssistantNarrationTracker();
    tracker.note(turnStarted("t1", "turn-1"));
    tracker.note(completed("t1", "turn-1", "I'll open Notepad and write a short note on Dennis Ritchie."));
    expect(tracker.forTool("t1", "turn-1", { name: "execute" }))
      .toBe("I'll open Notepad and write a short note on Dennis Ritchie.");
  });

  it("uses one assistant sentence for one action, never twice", () => {
    const tracker = new AssistantNarrationTracker();
    tracker.note(turnStarted("t1", "turn-1"));
    tracker.note(delta("t1", "turn-1", "I'll open Notepad."));
    expect(tracker.forTool("t1", "turn-1", action)).toBe("I'll open Notepad.");
    expect(tracker.forTool("t1", "turn-1", action)).toBeNull();
  });

  it("forgets a finished turn", () => {
    const tracker = new AssistantNarrationTracker();
    tracker.note(turnStarted("t1", "turn-1"));
    tracker.note(delta("t1", "turn-1", "I'll open Notepad."));
    tracker.note({ type: "turn.completed", threadId: "t1", turnId: "turn-1", ok: true } as RuntimeEvent);
    expect(tracker.forTool("t1", "turn-1", action)).toBeNull();
  });

  it("never uses another turn's words", () => {
    const tracker = new AssistantNarrationTracker();
    tracker.note(turnStarted("t1", "turn-1"));
    tracker.note(delta("t1", "turn-1", "I'll open Notepad."));
    expect(tracker.forTool("t1", "turn-2", action)).toBeNull();
  });

  it("starts a new turn with no words", () => {
    const tracker = new AssistantNarrationTracker();
    tracker.note(turnStarted("t1", "turn-1"));
    tracker.note(delta("t1", "turn-1", "I'll open Notepad."));
    tracker.note(turnStarted("t1", "turn-2"));
    expect(tracker.forTool("t1", "turn-2", action)).toBeNull();
  });
});
