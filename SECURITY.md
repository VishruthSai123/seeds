# Security policy

## Reporting a vulnerability

Please do not open a public issue for a security problem.

- Use GitHub's private vulnerability reporting if it is enabled:
  <https://github.com/VishruthSai123/seeds/security/advisories/new>
- Otherwise, contact the maintainer at **VishruthSai123@users.noreply.github.com**.

Include the affected route or component, a reproduction, and the impact. Reports stay private until a fix is published.

## Trust model

Seeds is built for a computer its owner controls.

| Surface | Trust |
|---|---|
| Desktop window | The owner's session; its private per-launch capability is sent only by the app's own window. |
| Local server | Binds loopback. A loopback caller is the owner unless the server is explicitly running as a shared service. |
| Paired phone | A per-device session token, scoped to companion routes; it cannot approve owner-only settings. |
| Shared / hosted workspace | Service-trust loopback is default-deny outside `SERVICE_ALLOW`; a bot shell cannot use owner routes or approve its own card. |
| Away-from-home phone | A private Tailscale route to the PC, not a public tunnel. |

## Controls

- **Approval levels:** Ask, Auto-approve, and Full access; the safety floor cannot be granted away.
- **Exact commands:** remember one command, not a prefix or wildcard.
- **Bot box:** a boxed bot cannot read or write outside its workspace by default.
- **Secret redaction:** provider keys and held secrets are removed from messages, logs, call transcripts, and exports (`shared/redact.ts`).
- **Paired devices:** per-device tokens, revocation, and companion-only route scopes.
- **Owner capability:** a per-launch desktop capability protects mutations that only the app's own window may make.
- **Local-first data:** transcripts, memory, workspace files, and configuration stay on the machine unless a cloud service is explicitly connected.
- **No secrets in the repository:** keys, signing material, and user data are not committed.

## Threat model

| Threat | Mitigation |
|---|---|
| A web page a bot opens tries to drive the local server | Browser requests are not loopback-trusted; owner mutations require the desktop capability. |
| A paired phone is lost | Revoke the device; its session is scoped and cannot change owner settings. |
| A bot shell tries to act as the owner | Shared-service loopback is restricted to `SERVICE_ALLOW`; owner/admin routes require the owner session or capability. |
| A secret appears in a model reply or tool output | Held secrets are redacted before persistence, speech, export, and display. |
| A prompt injection asks for a risky action | Approval cards are rendered by the harness, not the model; Full access still respects the safety floor. |
| A tool runs outside its workspace | Bot box confines filesystem and process access by default. |
| An old session is replayed | Sessions are revocable and paired-device tokens are per-device. |

## Security boundaries in code

- `server/request-auth.ts` - loopback, origin, session, companion, owner capability, and service-trust rules.
- `shared/redact.ts` - secret redaction used by messages, speech, and exports.
- `server/live-call-controller.ts` - call transcripts redact held secrets before they are stored or spoken.
- `server/command-allowlist.ts` - exact-command grants.
- `server/bot-box/` - workspace confinement.

## Review checklist

1. Does the change expose a new route outside the owner/session/companion boundary?
2. Does it log, speak, export, or store a secret without `redactSecretsInText`?
3. Does it let a model approve its own card or bypass the safety floor?
4. Does it let one turn reuse another turn's capability?
5. Does it make the server reachable from off-machine without a paired session?

## Known limits

- A realtime voice provider owns audio output; provider-side retention is governed by that provider.
- A phone's local TTS voice depends on the installed engine.
- The full server test suite needs Node 24's SQLite/FTS5 runtime; this does not change the security model.
