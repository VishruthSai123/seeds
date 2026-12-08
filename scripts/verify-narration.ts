import assert from "node:assert/strict";

import { narrationFromAssistantText, narrationKey } from "../shared/live-narration.ts";

const cases = [
  {
    name: "the model's own pre-tool sentence is spoken",
    text: "I'll open Notepad for you.",
    action: { name: "Bash", step: { activity: "command", target: "notepad.exe" } },
    expected: "I'll open Notepad for you.",
  },
  {
    name: "a result sentence is rejected",
    text: "Done. Notepad is open.",
    action: { name: "Bash", step: { activity: "command", target: "notepad.exe" } },
    expected: null,
  },
  {
    name: "a URL is rejected",
    text: "I'll run curl https://example.com",
    action: { name: "Bash", step: { activity: "command", target: "curl" } },
    expected: null,
  },
  {
    name: "an unrelated sentence is rejected",
    text: "The weather is nice today.",
    action: { name: "Bash", step: { activity: "command", target: "notepad.exe" } },
    expected: null,
  },
  {
    name: "a tool event with no step infers the action from the tool name",
    text: "I'll open Notepad and write a short note on Dennis Ritchie.",
    action: { name: "execute" },
    expected: "I'll open Notepad and write a short note on Dennis Ritchie.",
  },
  {
    name: "no assistant text stays silent",
    text: "",
    action: { name: "execute" },
    expected: null,
  },
];

for (const item of cases) {
  assert.equal(narrationFromAssistantText(item.text, item.action), item.expected, item.name);
}

assert.equal(
  narrationKey({ name: "Bash", itemId: "item-7", narration: "I'll open Notepad." }),
  "item-7",
  "a stable item id is the dedupe key",
);

assert.equal(
  narrationKey({ name: "Bash", narration: "I'll open Notepad.", step: { activity: "command", target: "notepad.exe" } }),
  "Bash|command|notepad.exe|I'll open Notepad.",
  "a tool without an item id keys on the action",
);

console.log(`narration verified: ${cases.length} cases, 2 keys`);
