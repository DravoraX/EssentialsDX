# September 28–29 verification — durable moderation Discord outbox

Development artifact: EssentialsDX-0.1.0.jar.
The previously verified [TPA artifact](DEVELOPMENT_VERIFICATION_2026-09-28.md) remains
unchanged. This increment is complete within the tested scope; the full project is
not finished or production-certified.

## Scope

Case/punishment/revocation notices now share the local SQLite audit transaction.
The delivery worker resumes stored work, reserves attempts before HTTP, persists
backoff, limits capacity/retention/attempts, suspends rejected credentials, and
keeps old routes from leaking into a newly configured destination. Public chat
and presence retain the existing ephemeral queue. There is no remote command
execution, inbound bot integration or evidence forwarding.

This cannot promise exactly-once remote delivery. The stable visible notice UUID
supports duplicate recognition after uncertain HTTP success. Full queue admission
discards are explicit counters, not claims that all notices will reach Discord.
The owner guide and module YAML explain these tradeoffs.

## Automated verification

Focused storage/Discord/case run: 52 passed. The later full Java 21
`test verifyObfuscatedJar --offline --no-daemon --console=plain --max-workers=1`
completed in 5m23s: **535 total, 534 passed, one optional PostgreSQL skip,
zero failures/errors**. This includes four actual subprocess abrupt-exit cases:
committed, uncommitted, reserved notification and acknowledged notification.

Obfuscation verification: 230 renamed classes, preserved resources/notices, no
packaged sources/private mapping. An independent public API consumer compiled
against the exact obfuscated JAR and Spigot API without project class/source output.
All 287 source/resource/test files matched the mirror by SHA-256.

Distributed SHA-256: `e0d394cdc6582a873ec65f810a106260b0ae108de0bdf50027d90dd206571a85`.
Size: 15,653,064 bytes; internal version remains `0.1.0-SNAPSHOT`.
Private evidence: `private/build-20260928-outbox`.

Coverage includes transaction rollback, disabled/import privacy, restart retry
identity/deadline, stale acknowledgements, capacity/expiry/attempt caps, route
changes, persisted HTTP backoff/suspension, redacted errors and dispatcher shutdown.

## Acceptance boundaries

- Paper and Folia 1.21.11 selected native checks passed on this exact artifact;
  detailed scope is below. This is not every command, permission provider, platform
  or Minecraft version. No Spigot/Purpur/26.x acceptance is claimed on this JAR.
- No real Discord channel has been contacted. Mock transport success is not
  owner-authorized external integration acceptance.
- Other [release gates](RELEASE_GATES.md) remain open, including native sale crash
  reconciliation, ordinary player data, Spigot generation and the complete platform matrix.

## Native Folia 1.21.11

Exact candidate on Folia build 14 (`529aabc`, Java 21, two region workers) passed:

- 13 moderation/diagnostic checks: inspector, RTP doctor, private support report,
  non-OP denials, durable report, assignment, evidence, appeal, correction audit,
  case close, cross-player mute, mute enforcement and audited revocation.
- Seven `/tpaauto` checks, including five-second countdown and reconnect reset.
- Balance, all six native workstations, home save/teleport/removal.
- Admin disable/enable and RTP Overworld/Nether/End: observed arrival in
  6.056s / 7.007s / 6.822s respectively, including warm-up. Every destination
  showed 5/4/3/2/1 title packets and remained connected for ten seconds after arrival.

The fixture remained running across the conversation interruption, from September
28 14:46 until September 29 08:23 (local +02:00). It was idle after the clients
left. Final doctor status was HEALTHY; zero active teleports, retained chunks,
pending TPA requests and queued writes. Moderation worker metrics recorded 4,238
operations including idle polls, zero failures, 0.36ms average/62.63ms maximum.
Whole-server JVM heap was 275MB at the final sample, versus 514MB before gameplay;
these are not plugin-only allocations or controlled post-GC measurements. This is
an incidental idle observation, **not** a sustained multiplayer/memory-leak test.

Clean stop completed with exit code 0 at 08:23:41. Read-only post-stop SQLite
verification passed integrity_check, confirmed 13 punishment audit rows and 31
case audit rows, and found zero queued/delivered/discarded/retried notices while
Discord was disabled. No plugin exceptions or ownership errors appeared in the
retained log. No real webhook was contacted.

Evidence in `private/build-20260928-outbox/native`:

- `folia-outbox.log`
- `moderation-diagnostics-25580-1790599640340.jsonl`
- `tpa-auto-25580-1790599664740.jsonl`
- `runtime-smoke-25580-1790599706722.jsonl`
- `rtp-admin-25580-1790599747893.jsonl`

## Native Paper 1.21.11

Paper build 132 (`c5eb079`, Java 21) passed the same 13 moderation/diagnostic checks,
seven `/tpaauto` checks, balance/six native workstations/home flow and admin module
disable/enable. All three RTP destinations passed with 5/4/3/2/1 titles and ten-second
post-arrival connection checks: 5.607s Overworld, 6.541s Nether, 5.505s End, including
warm-up. These are observations on this disposable fixture, not latency guarantees.

Final doctor was HEALTHY, with zero active teleports, retained chunks, pending TPA
requests and queued writes; one recent cooldown remained. Clean shutdown completed
with exit code 0 at September 29 08:29:02 +02:00. No plugin exceptions or ownership
errors appeared in the retained log. Post-stop SQLite integrity_check passed, with
eight punishment audit rows, 18 case audit rows and zero outbox activity while
Discord was disabled. Neither test server remains running.

Evidence in `private/build-20260928-outbox/native`:

- `paper-outbox.log`
- `moderation-diagnostics-25579-1790663148974.jsonl`
- `tpa-auto-25579-1790663171650.jsonl`
- `runtime-smoke-25579-1790663234743.jsonl`
- `rtp-admin-25579-1790663257059.jsonl`

`tools/verification/moderation-outbox-check.cjs` is a read-only, stopped-fixture-only
schema/privacy/diagnostic/integrity check. It is not included in the distributed JAR.

## Remaining work and rating

The [release gates](RELEASE_GATES.md) retain every unresolved category: Spigot fresh
generation; sale/inventory and external-provider recovery; ordinary home/profile
durability; maintenance/IP bans; persistent speeds; audited clear-history; kit
command rewards; case GUI; real integrations and full version/feature/load/visual
acceptance. Public chat/presence notifications remain intentionally memory-only.

Overall readiness remains **6.5/10** (engineering judgment). A tested durable
notification workflow is progress, but cannot offset the unresolved sale/player-data
and platform release gates or establish zero leaks/backdoors/security defects.
