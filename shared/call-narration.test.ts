import { describe, expect, it } from "vitest";

import {
  CALL_NARRATION_PRIORITY,
  CallNarrationState,
  callIntent,
  cleanCallNarration,
  groundedCallNarration,
} from "./call-narration.ts";

const action = (overrides: Partial<Parameters<CallNarrationState["activity"]>[0]> = {}) => ({
  at: 1_000,
  name: "Bash",
  step: { activity: "command", target: "tests" },
  ...overrides,
});

describe("call narration", () => {
  it("starts with the assistant's own sentence and sequenced metadata", () => {
    const call = new CallNarrationState("thread-1", "bot-1");
    const event = call.activity(action({ narration: "I'll run the tests now." }));

    expect(event).toMatchObject({
      kind: "call.narration",
      threadId: "thread-1",
      botId: "bot-1",
      phase: "start",
      text: "I'll run the tests now.",
      priority: CALL_NARRATION_PRIORITY.start,
      seq: 1,
      at: 1_000,
      expiresAt: 31_000,
    });
  });

  it("never speaks a result, URL, command, JSON, or secret", () => {
    const call = new CallNarrationState("thread-1");
    expect(cleanCallNarration("Done. The tests passed.")).toBeNull();
    expect(call.activity(action({ narration: "Done. The tests passed." }))?.text).toBe("Working on tests now.");
    expect(call.activity(action({ narration: "I'll open https://example.com" }))).toBeNull();
    expect(call.activity(action({ narration: "I'll run npm test" }))).toBeNull();
    expect(call.activity(action({ narration: "I'll use {\"file\": \"x\"}" }))).toBeNull();
    expect(cleanCallNarration("I'll open notepad.")).toBe("I'll open notepad.");
    expect(cleanCallNarration("I'll open https://example.com")).toBeNull();
  });

  it("reads the person's request as one imperative, and refuses commands and paths", () => {
    expect(callIntent("Can you open Notepad for me?")).toEqual({ verb: "open", object: "Notepad" });
    expect(callIntent("please run the tests")).toEqual({ verb: "run", object: "the tests" });
    expect(callIntent("check my downloads folder")).toEqual({ verb: "check", object: "my downloads folder" });
    expect(callIntent("open Notepad and type hello")).toEqual({ verb: "open", object: "Notepad" });
    expect(callIntent("run npm test")).toBeNull();
    expect(callIntent("open C:\\Users\\me\\secret.txt")).toBeNull();
    expect(callIntent("open https://example.com")).toBeNull();
    expect(callIntent("delete everything")).toBeNull();
  });

  it("composes a line from the request, not a phrase table", () => {
    expect(groundedCallNarration({ name: "Bash", step: { activity: "command", target: "pnpm test" }, intent: "run the tests" }))
      .toBe("Running the tests now.");
    expect(groundedCallNarration({ name: "computer", step: { activity: "computer", target: "Notepad" }, intent: "open Notepad" }))
      .toBe("Opening Notepad now.");
    expect(groundedCallNarration({ name: "Read", step: { activity: "read", target: "downloads" }, intent: "check my downloads folder" }))
      .toBe("Checking my downloads folder now.");
    expect(groundedCallNarration({ name: "WebSearch", intent: "find flights to Mumbai" }))
      .toBe("Searching for flights to Mumbai now.");
  });

  it("falls back to the real activity and target when there is no usable request", () => {
    const call = new CallNarrationState("thread-1");
    expect(call.activity(action({ narration: null }))?.text).toBe("Working on tests now.");
    expect(groundedCallNarration({ name: "Read", step: { activity: "read", target: "README" } })).toBe("Checking README now.");
    expect(groundedCallNarration({ name: "Bash", step: { activity: "command", target: "rm -rf /" } })).toBe("Running that now.");
    expect(groundedCallNarration({ name: "WebSearch" })).toBe("Checking that now.");
  });

  it("uses the elapsed time for a long command instead of repeating the start", () => {
    const call = new CallNarrationState("thread-1");
    call.activity(action({ narration: null, intent: "run the tests" }));
    call.activity(action({ at: 2_000, narration: null, intent: "run the tests", step: { activity: "read", target: "logs" } }));
    const progress = call.tick(13_000);
    expect(progress?.text).toBe("Still working on the tests; I'll tell you when that's done.");
  });

  it("coalesces noisy activities and emits at most one progress line every 12 seconds", () => {
    const call = new CallNarrationState("thread-1");
    call.activity(action({ narration: "I'll start.", at: 1_000 }));
    call.activity(action({ at: 2_000, narration: null, step: { activity: "read", target: "logs" } }));
    call.activity(action({ at: 3_000, narration: null, step: { activity: "write", target: "report" } }));

    expect(call.tick(10_000)).toBeNull();
    const progress = call.tick(13_000);
    expect(progress).toMatchObject({
      phase: "progress",
      text: "Still making that change; I'll tell you when it's in.",
      priority: CALL_NARRATION_PRIORITY.progress,
      seq: 2,
    });
    expect(call.tick(13_001)).toBeNull();
  });

  it("drops a stale activity instead of describing the past", () => {
    const call = new CallNarrationState("thread-1");
    call.activity(action({ at: 1_000, narration: "I'll start." }));
    call.activity(action({ at: 2_000, narration: null, step: { activity: "read", target: "logs" } }));
    expect(call.tick(23_000)).toBeNull();
  });

  it("does not repeat the same action key or the same words under a new key", () => {
    const call = new CallNarrationState("thread-1");
    call.activity(action({ itemId: "item-1", narration: "I'll start." }));
    call.activity(action({ itemId: "item-1", at: 4_000, narration: null, step: { activity: "read", target: "logs" } }));
    expect(call.tick(20_000)).toBeNull();

    const again = new CallNarrationState("thread-2");
    expect(again.activity(action({ itemId: "a", narration: null }))?.text).toBe("Working on tests now.");
    expect(again.activity(action({ itemId: "b", at: 2_000, narration: null }))).toBeNull();
  });

  it("holds a finish line briefly, then lets the final answer cancel it", () => {
    const call = new CallNarrationState("thread-1");
    call.activity(action({ itemId: "item-1", narration: "I'll start.", at: 1_000 }));
    call.finished({ at: 11_000, itemId: "item-1", ok: true });
    expect(call.tick(11_200)).toBeNull();
    const finish = call.tick(11_900);
    expect(finish).toMatchObject({
      phase: "progress",
      text: "That step is finished; I'm checking what came back.",
      priority: CALL_NARRATION_PRIORITY.finish,
    });

    const cancelled = new CallNarrationState("thread-2");
    cancelled.activity(action({ itemId: "item-1", narration: "I'll start.", at: 1_000 }));
    cancelled.finished({ at: 11_000, itemId: "item-1", ok: true });
    cancelled.end(11_100, "message-1");
    expect(cancelled.tick(12_000)).toBeNull();
  });

  it("an end event cancels pending progress and outranks it", () => {
    const call = new CallNarrationState("thread-1");
    call.activity(action({ narration: "I'll start." }));
    call.activity(action({ at: 2_000, narration: null, step: { activity: "read", target: "logs" } }));
    const end = call.end(5_000, "message-1");

    expect(end).toMatchObject({
      phase: "end",
      text: "",
      priority: CALL_NARRATION_PRIORITY.end,
      messageId: "message-1",
      expiresAt: 65_000,
    });
    expect(call.tick(20_000)).toBeNull();
    expect(call.activity(action({ at: 21_000, narration: "I'll keep going." }))).toBeNull();
  });
});
