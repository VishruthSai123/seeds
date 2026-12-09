# Connection lifecycle

Seeds pairs a phone once and then reconnects without asking the person to pick a
network or copy an address. This document is the contract for that lifecycle.

## Pairing identity

- A pairing carries a one-time credential and a long-lived per-device token.
- The authenticated pairing response includes the server's stable
  `serverEnvironmentId`; the phone stores it with the connection.
- A route is an address for that identity, not a separate computer. Pairing again
  on a new route merges into the existing connection by `serverEnvironmentId`
  before falling back to route matching, so one computer does not become two.
- A phone paired on the home network is consent for this server, not for one IP.
  The device token still authenticates every route.

## Route priority

The host advertises complete origins in this order, best first:

| Priority | Route | Why |
|---|---|---|
| 0.. | LAN address | Fastest, private, no VPN or relay. |
| 50 | Bonjour `.local` | The same LAN when its address changed. |
| 100 | Tailscale MagicDNS `*.ts.net` | Works away from home, protected by WireGuard. |
| 900 | Managed hosted HTTPS | The relay/cloud fallback when a direct route is not available. |
| 950+ | Custom HTTPS origins | Self-hosted reverse proxies, after the managed route. |

Protected routes never downgrade to cleartext. A LAN pairing may upgrade to
Tailscale or hosted HTTPS; a Tailscale pairing never falls back to cleartext LAN.
The order is re-asserted by the authenticated endpoint snapshot after every
successful stream, so a transient failover does not permanently promote a route.

## State machine

| State | Meaning |
|---|---|
| `Connecting` | A route is being dialled or a stream is waiting for its hello. |
| `Live` | The stream said hello; events and actions flow. |
| `Offline(message)` | No route is currently carrying the stream; the message says what happens next. |
| `Unauthorized` | The device token is genuinely invalid; re-pair. |

- The stream must say hello within **15 seconds**. A socket that connects but
  never sends a hello is treated as a dead route, closed, and the next candidate
  is tried.
- On failure the state becomes `Offline` immediately, with the failed route and
  the next route when one exists. The retry delay is 1s, then 2, 4, 8, capped at
  15s, so the UI never sits in an indefinite spinner.
- Pull-to-refresh waits up to 10 seconds for a settlement. If the stream has not
  left `Connecting`, the state becomes `Offline("Your computer didn't answer.
  Trying again…")`; the background retry continues.
- Only HTTP 401 produces `Unauthorized` and asks for a new pairing. A timeout,
  DNS failure, refused connection, gateway error, or dead stream does not.

## Network changes

Android registers a default-network callback. On `onAvailable`/`onLost` it calls
`Session.networkChanged(online)`:

- offline: cancel the socket that belonged to the old network and show
  `You're offline.`
- online: reset backoff, rebuild the candidate walk from the stored connection,
  and redial immediately.

This covers Wi-Fi to cellular and back, VPN/Tailscale toggles, a changed LAN IP,
and a network returning after sleep. The same reconnect path handles server
restarts and foreground/background transitions.

## Security boundaries

- The companion port is authenticated by the per-device token; route changes do
  not create an unauthenticated listener.
- LAN is cleartext but private and consent-bound to the exact origin shown at
  pairing. Tailscale is WireGuard-protected and only reachable inside the
  person's tailnet. Hosted routes are HTTPS.
- The server refuses a request whose `Host` names another computer, and refuses a
  loopback identity from off-machine.
- A phone can only add a route for the same server identity; a different
  server's pairing is a separate connection.

## Remaining limitations

- Tailscale must be installed, signed in, and running on both devices for the
  tailnet route. The app never starts or signs in Tailscale itself; it detects
  readiness and enables the route when a pairing starts.
- The managed hosted relay is used only when configured. Without it and without
  Tailscale, a phone that leaves the LAN is offline; it does not fall back to a
  public, unauthenticated tunnel.
- A LAN route remains bound to the exact origin consented at pairing. If the
  host's LAN address changes and Tailscale is unavailable, the phone reports
  offline rather than silently trusting a different cleartext address.
- The 15-second hello deadline is a trade-off: a very slow first byte on a poor
  link is treated as a dead route. The next retry uses the same route again
  after backoff, so a transient slow start still recovers.

## Verification

```sh
cd android
./gradlew :core:test --tests "com.openmausbot.companion.core.SessionTest"
./gradlew :core:test --tests "com.openmausbot.companion.core.RouteConsentTest"
./gradlew :core:test --tests "com.openmausbot.companion.core.ConnectionRegistryTest"
```

The host route order is covered by `companion/test/endpoints.test.ts`:

```sh
pnpm exec vitest run companion/test/endpoints.test.ts
```

Real-device checks: pair at home, leave Wi-Fi with Tailscale on, toggle
Tailscale off/on, switch Wi-Fi/cellular, restart the desktop server, sleep/wake
the PC, and background/foreground the Android app. In every case the phone must
either reconnect or show `Offline` with a next step; it must not remain in
`Connecting`.
