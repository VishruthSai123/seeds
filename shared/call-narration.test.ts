import { describe, expect, it } from "vitest";

import {
  CALL_NARRATION_PRIORITY,
  CallNarrationState,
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
    expect(call.activity(action({ narration: "Done. The tests passed." }))?.text).toBe("Running tests.");
    expect(call.activity(action({ narration: "I'll open https://example.com" }))).toBeNull();
    expect(call.activity(action({ narration: "I'll run npm test" }))).toBeNull();
    expect(call.activity(action({ narration: "I'll use {\"file\": \"x\"}" }))).toBeNull();
    expect(cleanCallNarration("I'll open notepad.")).toBe("I'll open notepad.");
    expect(cleanCallNarration("I'll open https://example.com")).toBeNull();
  });

  it("falls back to a grounded activity line when the assistant did not narrate", () => {
    const call = new CallNarrationState("thread-1");
    expect(call.activity(action({ narration: null }))?.text).toBe("Running tests.");
    expect(groundedCallNarration({ name: "Read", step: { activity: "read", target: "README" } })).toBe("Reading README.");
    expect(groundedCallNarration({ name: "Bash", step: { activity: "command", target: "rm -rf /" } })).toBe("Running a command.");
    expect(groundedCallNarration({ name: "WebSearch" })).toBe("Searching for the web.");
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
      text: "Writing report.",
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

  it("does not repeat the same action key", () => {
    const call = new CallNarrationState("thread-1");
    call.activity(action({ itemId: "item-1", narration: "I'll start." }));
    call.activity(action({ itemId: "item-1", at: 4_000, narration: null, step: { activity: "read", target: "logs" } }));
    expect(call.tick(20_000)).toBeNull();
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
