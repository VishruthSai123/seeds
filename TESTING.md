# Testing

The repository contains the focused narration tests for the desktop app, server, and Android companion, plus a zero-dependency check that exercises the narration extractor directly.

## Zero-dependency check

```sh
node --experimental-strip-types scripts/verify-narration.ts
```

This imports the real `shared/live-narration.ts` and asserts the feature's contract: the model's own pre-tool sentence is kept, result sentences and URLs are rejected, a tool event without a step infers the action, empty text stays silent, and the dedupe key is stable. It needs no install, so it runs in seconds and is the check CI runs on every push.

## Focused suites

```sh
pnpm typecheck
pnpm lint

pnpm exec vitest run \
  shared/live-narration.test.ts \
  server/live-narration.test.ts \
  server/live-call-controller.test.ts \
  src/lib/live-activity.test.ts \
  src/lib/tool-step-label.test.ts \
  src/lib/friendly-activity.test.ts \
  server/routes/connectors-listing.test.ts \
  server/routes/team-map.test.ts \
  scripts/testing/file-size-ratchet.test.ts \
  scripts/testing/index-route-ratchet.test.ts
```

Android:

```sh
cd android
./gradlew :app:testDebugUnitTest --tests "com.openmausbot.companion.ui.CallRulesTest"
./gradlew :core:test --tests "com.openmausbot.companion.core.DecodingTest"
```

## Connection lifecycle

```sh
cd android
./gradlew :core:test --tests "com.openmausbot.companion.core.SessionTest"
./gradlew :core:test --tests "com.openmausbot.companion.core.RouteConsentTest"
./gradlew :core:test --tests "com.openmausbot.companion.core.ConnectionRegistryTest"
```

Host route order:

```sh
pnpm exec vitest run companion/test/endpoints.test.ts
```

These cover LAN → Tailscale policy migration, stable-server-identity merging, the
15-second hello deadline, network-change redial, backoff, and the refresh path
leaving `Connecting`. See [`docs/connection-lifecycle.md`](docs/connection-lifecycle.md).

## Call narration

```sh
pnpm exec vitest run shared/call-narration.test.ts server/call-narration-hub.test.ts
cd android
./gradlew :app:testDebugUnitTest --tests "com.openmausbot.companion.ui.CallRulesTest"
```

Covers phase ordering, 12-second coalescing, stale-event rejection, key dedupe,
unsafe/result rejection, quiet playback, expiry, and final-answer cancellation.
See [`docs/call-narration.md`](docs/call-narration.md).

## What the tests prove

- The model's own sentence becomes the narration, including tools with no `step`.
- A result sentence, a URL, a command, JSON, or a secret is never narrated.
- One sentence is consumed by one action; the next action with no new sentence is silent.
- The server speaks narration as `commentary` once per action, with no 4-second/30-second loop.
- The terminal answer is spoken separately; pre-tool prose is not treated as the final answer.
- Desktop and Android use the same `narration` field; Android dedupes by action key.
- A new server activity carries no generic `spoken` fallback.

## CI

`.github/workflows/quality.yml` runs `node scripts/verify-narration.ts` on Node 24 for every push and pull request. It is intentionally install-free: the badge reflects a real assertion about the feature code, not a dependency download. The focused suites above are run locally when a change touches the narration path.

## Environment note

Some server tests require Node 24's built-in SQLite with FTS5. The packaged Electron app uses that runtime. On Node 22, those specific tests are expected to be unavailable; the narration checks do not depend on them.
