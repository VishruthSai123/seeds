# Architecture map (verified against source)

This map was derived from the checked-out source, not from the README alone.
Line references are intentionally omitted; the files named are the stable
anchors.

```text
┌──────────────────────────── PC ─────────────────────────────┐
│                                                             │
│  Electron main (electron/main.mjs, electron/boot.mjs)       │
│   ├─ BrowserWindow → renderer (React/Vite, src/App.tsx)     │
│   ├─ companion sidecar (companion/src/index.ts)             │
│   │    :8810 devices (token, allowlist, SSE proxy)          │
│   │    :8811 local control (pairing/revocation)             │
│   │    E2E transport (Noise + yamux)                        │
│   ├─ CUA host → cua-driver 0.63.3 (Windows/macOS/Linux)     │
│   └─ packaged harness child (dist-server/server/index.js)   │
│                                                             │
│  Harness (server/index.ts) ← HTTP/WS/SSE on 127.0.0.1:8799  │
│   ├─ store + SQLite: messages, runtime, bursts, memory      │
│   ├─ provider registry / drivers (server/drivers/*)         │
│   ├─ agent turns, approvals, routines, jobs, channels       │
│   ├─ MCP proxies (stdio/HTTP), browser, computer-use tools  │
│   └─ session registry + pairing + device revocation         │
│                                                             │
│  Optional: webhook receiver :8800, relay client, Tailscale, │
│  Cloudflare tunnel, cloud computer providers, Composio       │
└─────────────────────────────────────────────────────────────┘
             ▲ direct LAN / Tailscale / relay (sealed bytes)
             │
┌────────────┴──────────────┐
│ Android companion         │
│  Kotlin + Jetpack Compose │
│  :core protocol           │
│  :app UI                  │
│  /api/pair → bearer token │
│  /api/bots, /api/events   │
│  SSE + reconnect          │
└───────────────────────────┘
```

## Desktop and backend

- **Renderer**: `src/App.tsx` and `src/components/` are a React 19 app built by
  Vite. In development it runs on `127.0.0.1:5199`; Vite proxies `/api` and the
  environment descriptor to the harness on `127.0.0.1:8799`
  (`vite.config.ts`). In a package, the harness serves the built `ui/` files.
- **Electron**: `electron/boot.mjs` enables the compile cache and loads
  `electron/main.mjs`. The main process owns windows, native menus, the preload
  bridge, the sidecar, native computer-use, speech helpers, updates, and
  packaged/embedded server lifecycle. It is also the process that may spawn the
  packaged harness on Electron's own Node (`ELECTRON_RUN_AS_NODE` pattern).
- **Harness**: `server/index.ts` is the single HTTP/WebSocket/SSE owner. It
  loads `server/config.ts`, `server/store.ts`, the provider registry, sessions,
  threads/messages, routines, jobs, feature routes, and listeners. The CLI entry
  is `server/cli.ts` (aliased by `server/openmausbot.ts` and `pnpm omb`).
- **Data**: unless `OMB_DATA_DIR` is set, the folder is
  `~/.openmausbot` (`server/data-dir.ts`). It holds `bots.json`, SQLite
  databases (`messages.db`, `runtime.db`, `bursts.db`), sessions, memory,
  routine/job state, connected-app state, and engine homes. The data folder is
  the persistence boundary; backups and imports move it as a unit.
- **Engines**: `server/drivers/` implements Claude, Codex, Grok, ACP agents,
  OpenAI-compatible endpoints, Copilot, Cursor, Cline, local/BYOK providers,
  and more. Bots select an `instanceId` + model. A turn is dispatched by the
  harness, which spawns the CLI/API and streams deltas and tool cards back to
  the renderer.
- **Tools and approvals**: tool schemas, permission/proxy processes, command
  allowlists, safety-floor checks, and approval cards live in `server/` and
  `shared/`. Sensitive actions are gated; the UI can Allow/Deny or answer a
  question inline.
- **Computer use**: `electron/main.mjs` owns `cua-driver` and exposes only an
  MCP proxy to the harness (`server/computer-*`, `server/local-computer*`).
  Windows packages the embedded CUA host; no separate Cua install is needed.
  The harness never spawns the driver itself. Cloud/Boat and Local VM providers
  are separate paths.
- **Browser use**: Electron `WebContentsView`/`webContents.debugger` (CDP) with
  per-bot persistence; the harness receives a narrow MCP integration.
- **MCP and apps**: `server/mcp-*` handles stdio/HTTP MCP servers and OAuth.
  `connector/` and `cloudflare/composio-broker/` implement Composio Sessions
  and the connected-app broker. Keys are stored by the host, not in the phone.

## Companion sidecar and phone transport

- `companion/src/index.ts` is the sidecar: devices on `:8810`, local control on
  `:8811`, and the harness on loopback `:8799`. It enforces a default-deny route
  allowlist (`companion/src/routes.ts`), response scrubbing, device tokens,
  revocation, and SSE replay.
- **Pairing**: the host opens a one-time pairing window (`server/sessions.ts`),
  prints a short code, and (for a phone) builds an `openmausbot://pair` link via
  `packages/phone-protocol/src/pairing-link.ts`. The link carries the one-time
  `omb_pair_…` credential, address, name, optional hosts/endpoints, and an
  optional E2E descriptor. `POST /api/pair` redeems it once and returns the
  device token; the app then uses `Authorization: Bearer …` on `/api/bots`,
  `/api/events` (SSE), messages, cards, and other allowlisted routes.
- **E2E**: `companion/src/e2e/README.md` is the normative wire spec:
  `Noise_NKpsk0_P256_AESGCM_SHA256`, yamux streams, a P-256 transport key pinned
  by the QR, and a relay admission value derived from the token. The relay
  (`relay/src/`) forwards sealed bytes and cannot open them. Direct LAN/Tailscale
  routes use the same encrypted session. Hosted HTTPS is a separate browser
  route; a hosted URL is never used for the E2E encrypted path.
- **Standalone servers**: a self-hosted `openmausbot serve` answers `/api/pair`
  directly and can use `--relay` for phones without an inbound port. The desktop
  uses the sidecar. Both use the same E2E responder/key schedule
  (`companion/src/e2e/`).
- **Android**: `android/core` is a Kotlin port of the iOS `CompanionCore`
  protocol; `android/app` is the Compose UI (onboarding, QR/manual pairing,
  threads, chat, SSE, approvals, notifications, settings, computer viewing,
  voice). The app is a thin client: it does not run an agent or store the
  harness transcript. It persists the pairing token in Android Keystore-backed
  encrypted storage.

## Remote connectivity

- **LAN**: opt-in `--lan` binds every private IPv4 and rejects non-private peer
  addresses (`server/lan-address.ts`). The QR shows a private `http://` route.
- **Tailscale**: desktop `Settings → Devices → Private network` uses the
  installed Tailscale; `https://<name>.ts.net` or `http://<name>.ts.net:8799`
  with Tailscale's WireGuard protection. Every client still pairs with a
  one-time code and has its own revocable session.
- **Relay**: `--relay` dials out to Seeds Relay; phones need no open port. The
  relay sees only sealed bytes. Relay credentials are expiring; devices can be
  revoked. A relay token and a tunnel address are mutually exclusive by design.
- **Hosted/tunnel**: Cloudflare tunnel via the packaged cloudflared helper; the
  harness validates the public origin and uses session auth. The companion
  sidecar adds its own origin checks.
- **Web app**: the browser UI is installable as a PWA (manifest, safe areas,
  no service worker/offline chat). It uses the normal pairing flow and HTTPS.

## Integrations

- **Composio**: connected apps marketplace, OAuth sessions, app events, and
  per-bot tool scoping via the broker.
- **Boat / cloud computers**: hosted Linux desktops; **Local VM** uses the host
  VM runtime; **this computer** uses CUA after explicit opt-in.
- **MCP**: user-defined servers, OAuth, stdio/HTTP transports, tool discovery,
  result budgets.
- **1Password/Bitwarden**: secret providers are host-side; only ciphertext or
  provider references reach the phone.
- **Email/calendar/Slack/Postiz/X**: host-side connectors with their own auth
  and scopes. None was configured in this verification.

## Trust boundaries

1. Harness loopback owner (development) or a signed-in session (server/team).
2. Sidecar device token + allowlist; never a general-purpose proxy.
3. Phone E2E PSK; relay is untrusted for payload content.
4. Pairing credentials are one-time and expire; device revocation is live.
5. Computer control requires explicit platform consent and the CUA host; it is
   never exposed by the phone pairing API as an unauthenticated port.
6. `enterprise/` is optional and separately licensed; the OSS server works
   without it (verified by the packaged-server smoke test).
