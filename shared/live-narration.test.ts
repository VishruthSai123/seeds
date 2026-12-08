import { describe, expect, it } from "vitest";

import { narrationFromAssistantText, narrationKey } from "./live-narration";

describe("narrationFromAssistantText", () => {
  it("keeps the assistant's own sentence when it names the action's target", () => {
    expect(narrationFromAssistantText("I'll open Notepad for you.", {
      name: "Bash",
      step: { activity: "command", target: "notepad.exe" },
    })).toBe("I'll open Notepad for you.");
  });

  it("reads the last sentence, not the whole plan", () => {
    expect(narrationFromAssistantText("First I'll check the folder.\n\nI'll open Notepad now.", {
      name: "Bash",
      step: { activity: "command", target: "notepad.exe" },
    })).toBe("I'll open Notepad now.");
  });

  it("accepts an action verb when the target is only a command", () => {
    expect(narrationFromAssistantText("I'll run the tests.", {
      name: "Bash",
      step: { activity: "command", target: "pnpm test" },
    })).toBe("I'll run the tests.");
  });

  it("never narrates a result or a past-tense claim", () => {
    expect(narrationFromAssistantText("Done. Notepad is open.", {
      name: "Bash",
      step: { activity: "command", target: "notepad.exe" },
    })).toBeNull();
    expect(narrationFromAssistantText("I'll check if Notepad is open.", {
      name: "Bash",
      step: { activity: "command", target: "notepad.exe" },
    })).toBe("I'll check if Notepad is open.");
  });

  it("never narrates an unrelated sentence", () => {
    expect(narrationFromAssistantText("The weather is nice today.", {
      name: "Bash",
      step: { activity: "command", target: "notepad.exe" },
    })).toBeNull();
  });

  it("never narrates a command, URL, JSON or code", () => {
    expect(narrationFromAssistantText("I'll run curl https://example.com", {
      name: "Bash",
      step: { activity: "command", target: "curl" },
    })).toBeNull();
    expect(narrationFromAssistantText("I'll run {\"open\": \"notepad\"}", {
      name: "Bash",
      step: { activity: "command", target: "notepad" },
    })).toBeNull();
  });

  it("infers the activity when a tool event has no step", () => {
    expect(narrationFromAssistantText("I'll open Notepad and write a short note on Dennis Ritchie.", {
      name: "execute",
    })).toBe("I'll open Notepad and write a short note on Dennis Ritchie.");
  });

  it("accepts a command sentence that says bring and put", () => {
    expect(narrationFromAssistantText("I'll bring Notepad up and put a short Dennis Ritchie note in its tab.", {
      name: "execute",
    })).toBe("I'll bring Notepad up and put a short Dennis Ritchie note in its tab.");
  });

  it("accepts a list command", () => {
    expect(narrationFromAssistantText("I'll list the files in the current folder.", {
      name: "execute",
    })).toBe("I'll list the files in the current folder.");
  });

  it("accepts a look command", () => {
    expect(narrationFromAssistantText("I'll look through the files in your current working folder and tell you what's there.", {
      name: "execute",
    })).toBe("I'll look through the files in your current working folder and tell you what's there.");
  });

  it("returns null when the assistant said nothing", () => {
    expect(narrationFromAssistantText("", { name: "Bash" })).toBeNull();
  });

  it("redacts a secret before it can be spoken", () => {
    const key = `sk-${"a".repeat(40)}`;
    const line = narrationFromAssistantText(`I'll open Notepad with ${key}.`, {
      name: "Bash",
      step: { activity: "command", target: "notepad.exe" },
    });
    expect(line).not.toBeNull();
    expect(line).not.toContain(key);
  });
});

describe("narrationKey", () => {
  it("uses the tool item so a patched activity stays one narration", () => {
    const tool = { name: "Bash", itemId: "item-1", narration: "I'm opening Notepad.", step: { activity: "command", target: "notepad.exe" } };
    expect(narrationKey(tool)).toBe("item-1");
    expect(narrationKey({ ...tool, narration: "I'll open Notepad." })).toBe("item-1");
  });

  it("falls back to the action when an older event has no item id", () => {
    expect(narrationKey({ name: "Bash", step: { activity: "command", target: "notepad.exe" } }))
      .toBe("Bash|command|notepad.exe|");
  });
});
