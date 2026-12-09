import { describe, expect, it, vi } from "vitest";

import { createCallNarrationHub } from "./call-narration-hub.ts";

describe("call narration hub", () => {
  it("speaks the start, coalesces progress, and stops at the end", () => {
    vi.useFakeTimers();
    let clock = 1_000;
    vi.setSystemTime(clock);
    const events: Array<{ phase: string; text: string }> = [];
    const hub = createCallNarrationHub({
      broadcast: (event) => events.push({ phase: event.phase, text: event.text }),
      now: () => clock,
    });

    hub.activity({
      threadId: "t1",
      at: 1_000,
      name: "Bash",
      step: { activity: "command", target: "tests" },
      narration: "I'll run the tests.",
    });
    expect(events).toEqual([{ phase: "start", text: "I'll run the tests." }]);

    hub.activity({ threadId: "t1", at: 2_000, name: "Read", step: { activity: "read", target: "logs" } });
    clock = 13_000;
    vi.advanceTimersByTime(1_000);
    expect(events.at(-1)).toEqual({ phase: "progress", text: "Reading logs." });

    hub.end("t1", 14_000);
    expect(events.at(-1)?.phase).toBe("end");
    clock = 30_000;
    vi.advanceTimersByTime(1_000);
    expect(events.filter((event) => event.phase === "progress")).toHaveLength(1);

    vi.useRealTimers();
  });
});
