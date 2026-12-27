# September 28 development verification — TPA consent and Spigot investigation

## Status

Development artifact: EssentialsDX-0.1.0.jar.
The [September 24 recovery build](DEVELOPMENT_VERIFICATION_2026-09-24.md) is preserved.
The full project is not complete or production-certified.
Track outstanding requirements in [release gates](RELEASE_GATES.md).

## Changes

- `/tpaauto [on|off|status]` adds session-only, explicit consent to incoming `/tpa`.
  It requires both `essentialsdx.command.tpaauto` and `essentialsdx.command.tpa`.
  Disconnect/restart resets consent. `/tpahere` is always manual.
- Recipient permissions, consent and configuration are checked on the recipient's
  scheduler before resolving an immutable reviewed request. Replacement/expiry cannot
  silently resolve a different request. Normal rate limits, visibility, teleport
  safety and presentation remain in the existing flow.
- Added permission-inspector explanation, command/permission documentation, YAML
  comments, two configurable messages and a read-only help entry. Source command
  counts are now 111 canonical labels and 188 declared permission nodes.
- Spigot fallback chunk loads use one bounded queue: at most 256 waiting loads,
  one native load per tick across plugin callers. Rejection/shutdown settles queued
  futures. Paper/Folia's async path is unchanged. This does not bound the duration
  of a single native load or player destination chunk generation.

See [TPA owner guide](TPA_AUTO.md) for semantics and upgrade notes.

## Spigot investigation — September 25 candidate, not final TPA artifact

Queue-only candidate SHA-256:
`32c2d1f9d0b76f6685969f5d51b25783b25bcc83a98510b2e40ae83e85154039`.
Its full build passed 510 tests (509 passed, one optional PostgreSQL skip) and
obfuscation verification with 224 renamed classes. It was not distributed.

Spigot 1.21.11 4598's combined native run reached Overworld in 19.681s but the
Nether attempt still hit the unchanged 30-second client keepalive timeout. The
server reported 8.154s/8.932s tick stalls. Isolated retries later reached Nether
in 4.303s and End in 8.290s, with ten-second connection checks after arrival.
Those isolated passes do not erase the failed combined run or prove the fix.

The harness now acknowledges dimension changes and checks the connection after
arrival, instead of treating a position packet as complete acceptance. No client
timeout increase or unsafe off-thread world generation was used. The server shut
down cleanly. Logs/source/tests/mapping are privately archived in
`private/build-20260925-spigot`. The Spigot fresh-generation gate remains OPEN.

## Automated verification

Final candidate SHA-256:
`a49a7140aa6573a1845d5e826fd698ad2f0d2e8035c8259150791af0c5a6363e`.
Size 15,638,282 bytes; internal version `0.1.0-SNAPSHOT`.

Java 21 full `test verifyObfuscatedJar --offline --no-daemon --console=plain
--max-workers=1` completed successfully in 6m14s: **518 tests, 517 passed,
zero failures/errors, one optional PostgreSQL skip**. Obfuscation verification
reported 224 renamed classes, preserved resources/notices and no packaged Java
sources or private mapping. An independent public-API consumer compiled against
the exact obfuscated candidate and Spigot API, without project source/class output.
All 281 source/resource/test files match the build mirror by SHA-256.

## Native Folia verification

Folia 1.21.11 build 14 (`529aabc`, two region workers) passed the exact candidate:
automatic incoming `/tpa`, 5/4/3/2/1 title countdown, manual-only `/tpahere`, explicit
OFF, disconnect/reconnect reset, non-OP denial and both permissions explained by
the inspector. Initial requester/recipient commands ran on different Folia region
scheduler threads; the accepted teleport crossed from End to Overworld.

Doctor reported HEALTHY. End diagnostics showed zero active teleports, retained
chunks and queued writes. No plugin exceptions/ownership errors appeared in the
retained log. The server stopped cleanly with exit code 0. This short run is not a
memory-soak or actual LuckPerms revocation test.

Evidence: `tpa-auto-25580-1790576471484.jsonl` and
`private/build-20260928-tpa/native/folia-tpa.log`.

## Native Paper verification

Paper 1.21.11 build 132 (`c5eb079`) passed the same seven automatic-request checks
on the exact candidate. It also passed balance response, six native workstations,
home save/teleport/removal, admin module disable/enable and all three RTP destinations.
Each RTP showed 5/4/3/2/1 titles and remained connected for ten seconds after arrival.
Observed arrival times, including warm-up: 5.446s Overworld, 8.178s Nether, 8.953s End.

No plugin exceptions or ownership errors appeared in the retained gameplay log.
After a conversation interruption the process/session no longer existed, without
a recorded clean shutdown. The completed PASS records above are retained, but this
run does **not** claim a clean Paper shutdown. No test-server listeners remained.

Evidence in `private/build-20260928-tpa/native`:

- `tpa-auto-25579-1790576637617.jsonl`
- `runtime-smoke-25579-1790576682409.jsonl`
- `rtp-admin-25579-1790576703062.jsonl`
- `paper-tpa-runtime-rtp.log`

Sources, XML test results, private mapping, build log and API probe outputs are
archived separately from the distributed JAR. Earlier native evidence is not
automatically carried forward as full acceptance of this new artifact.

Unit coverage includes permission and configuration changes before the recipient
callback, direction restrictions, default-off consent, bad arguments, disconnect
reset, immutable reviewed acceptance, spam limits and inspector explanations.
Mocked permission checks do not certify actual contextual LuckPerms behavior.

This increment does not implement maintenance/IP bans, persistent speed settings,
clear-history auditing, kit command rewards, a full case GUI or a durable Discord
outbox. Inventory/SQL crash reconciliation, actual external provider testing,
ordinary home/profile commit-before-ack durability, full version acceptance,
rendered-client visuals/audio and long-duration capacity tests remain open.

Overall readiness remains **6.5/10**, an engineering judgment, not a measured
guarantee. Adding a tested command does not close the unresolved production gates.
