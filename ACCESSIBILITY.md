# Accessibility

The call and chat surfaces are designed to be usable without sight and without motion.

## Desktop

- The call status line and the live narration line are exposed as a polite live region, so a screen reader hears the action when it changes without interrupting speech.
- The call button, call-mode menu, hang-up control, and interrupt control have accessible names.
- The call-mode menu uses `role="menu"`, `menuitemradio`, `aria-checked`, and focus return to the trigger.
- The activity chip is a native `<details>` element with an accessible summary label.
- Keyboard focus stays inside the call controls; Escape/back closes the call menu.
- Motion respects `prefers-reduced-motion` through the shared motion helpers.

Key files:

- `src/components/CallView.tsx`
- `src/components/ToolActivity.tsx`
- `src/components/TurnNarrationRun.tsx`
- `src/components/WorkingIndicator.tsx`

## Android

- The call narration/status text uses a polite live region for TalkBack.
- The microphone/send, interrupt, end-call, and live-screen controls have content descriptions.
- Touch targets are at least 48 dp through the shared `TouchTarget` helper.
- The activity chip exposes one merged sentence to TalkBack.
- The call screen supports barge-in and a visible interrupt affordance.

Key files:

- `android/app/src/main/kotlin/com/openmausbot/companion/ui/CallScreen.kt`
- `android/app/src/main/kotlin/com/openmausbot/companion/ui/MessageRow.kt`
- `android/app/src/main/kotlin/com/openmausbot/companion/ui/ExecutionFeedback.kt`

## Manual checks

1. Enable a screen reader and start a call; confirm the status and narration are announced once, not on a timer.
2. Tab through the desktop call controls; confirm focus is visible and the menu returns focus to its trigger.
3. Enable reduced motion; confirm the working dots stop and the call remains usable.
4. On Android, enable TalkBack; confirm the call controls announce their purpose and the narration is announced once.
5. Check text contrast on the Midnight and Daylight surfaces for the status, chip, and call controls.

## Known limits

- The realtime voice provider owns audio output on desktop; captions remain available.
- The phone's local TTS voice depends on the device's installed engine and language pack.
