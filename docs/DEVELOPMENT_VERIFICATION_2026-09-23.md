# EssentialsDX — September 22–23 development verification

## Status

This verification increment is complete and packaged as
`dist/development-20260923-cases/EssentialsDX-0.1.0.jar`. It is a tested development
artifact, **not a production certification**. Previous distributions remain
preserved. The [requirements audit](FULL_PROMPT_AUDIT_2026-09-15.md) still
tracks the wider scope; this increment does not complete every earlier requirement.

## Changes in this increment

- Punishment issues and revocations now commit to local SQLite together with an
  append-only audit before success is acknowledged or the enforcement cache changes.
  Existing moderation YAML receives a verified backup and one-time import. A failed
  or uncertain commit pauses writes for review instead of blindly retrying.
- Folia target-authority snapshots and enforcement use the target's entity scheduler;
  the actor's permission checks and responses use the actor's owner. Pending work is
  bounded and stale authorization/history reviews are rejected. Cached event checks
  do not query SQL on chat, movement or login.
- `/report` and `/cases` add durable case IDs, assignment, notes, evidence, appeals,
  closing/reopening and an append-only event history. Reports never auto-punish.
  Previous evidence remains in the audit. All commands default to OP; grant
  `essentialsdx.command.report` explicitly to allowed player roles. Case management
  requires both `essentialsdx.command.cases` and `essentialsdx.cases.manage`.
- `/edx permissions check <online-player> <command> [self|others]` explains registered
  aliases, base/other-player nodes, module/command switches and known restrictions.
  It is a snapshot, not execution approval or a universal third-party permission debugger.
- `/edx doctor rtp <destination>` explains missing worlds, radius/border and height
  constraints, disabled profiles and the configuration keys to inspect. It does not
  load chunks or claim that a metadata check proves terrain safety.
- `/edx doctor report` emits allowlisted counters only, without raw configuration,
  logs, passwords, webhooks, player identities, addresses or coordinates. Nothing is uploaded.
- Opt-in Discord case/punishment notices contain only an opaque record ID, action and
  configured server label. Delivery is best-effort; the database remains authoritative.
- EssentialsDX command-spy/staff logs redact case/report arguments. Minecraft,
  proxies and other plugins may still log original commands independently. Use
  private reference IDs instead of secrets and protect server logs.
- New `modules/moderation/cases.yml`, updated help/permissions/configuration guidance,
  small-caps status headings and a configurable red/orange/lime ASCII console banner.
  The UI/UX skill informed explicit status labels and readable spacing, not color-only feedback.

## Important storage upgrade

**Stop and back up the whole EssentialsDX data directory before upgrading.**
Legacy `economy.backend: YAML` now imports once, with a verified backup, into
`<storage.economy-file>.sqlite`. Its original YAML is retained but is no longer
authoritative or updated. Fresh installations default to SQLite. Keep the legacy
backend setting on upgrade, or explicitly point `economy.sqlite-file` at that same
ledger when changing it. **Do not downgrade to a YAML-only build after transactions.**

Moderation/cases use `<storage.moderation-file>.sqlite`; they are local, not shared
network moderation. Never share SQLite through OneDrive or a network filesystem.
Use stopped-server backups for moderation, including any remaining WAL/SHM siblings.
See [storage and recovery](STORAGE_RECOVERY.md), [commands](COMMANDS.md), and
[permissions](PERMISSIONS.md) before deployment.

## Automated verification

Final build: `gradlew.bat test verifyObfuscatedJar --offline --no-daemon --console=plain`,
Java 21.0.12.1, isolated local build mirror; build succeeded in 6m30s.

- **469 tests: 468 passed, zero failures/errors, one skipped.** The optional external
  PostgreSQL integration test was skipped, not passed.
- **271 source/resource/test files match the build mirror**, zero differences.
- **55 YAML resources** parse and have named banners; command and permission guide
  consistency checks cover **110 canonical command labels and 187 declared nodes**.
- JaCoCo line coverage: 5,635 / 11,425 = **49.3%**; branch coverage: 3,101 / 7,400 =
  **41.9%**. These figures are not exhaustive feature coverage.
- **212 implementation classes renamed**; packaged resources/notices, no source or
  mapping in the JAR, and duplicate-entry checks passed.
- Independent API consumer compiled against the exact obfuscated JAR plus Spigot
  API, without project source/classes on its classpath.
- Final artifact SHA-256:
  `342840de97d3d8569c835417d301a9a06812c92cb9e0781d4813312b0c0426ee`.
  Size: **15,611,805 bytes**. Internal plugin version remains `0.1.0-SNAPSHOT`.

The final changes also protect case arguments from EssentialsDX's own command logs
and keep punishment reference IDs plain/copyable instead of small-capping their letters.
The broad suite covers permissions/aliases, YAML validation and failed reloads,
GUI revocation/rapid clicks, SQL sale rejection/disconnect/shutdown paths, transfer
idempotency/conservation, backup restoration, teleport cancellation/ownership and
moderation/case persistence. Mocked disconnect/save tests are not native crash-at-sale tests.

The subprocess crash tests terminate JVMs with `Runtime.halt` (no normal close or
shutdown hooks), reopen SQLite and check committed punishment/case records plus
rollback of an unfinished change. This is process-crash evidence, not proof against
all device, filesystem or power-loss failures.

## Native verification

Only disposable loopback fixtures were used; RCON/query are disabled and their
offline identities are test-only. No live server, hosting panel or external webhook
was changed. Both fixtures use Java 21.0.12.1 and the exact SHA-256 above.
Both fixtures were stopped after verification; test data and private evidence were
retained. No test server or bot was left running.

### Folia 1.21.11 build 14 (`529aabc`, two region workers)

Passed on the final artifact:

- Case creation, assignment, evidence, appeal, note, closure and audit display;
  missing-permission denials; permission inspector; RTP doctor and privacy report;
  cross-player temporary mute, enforced chat denial and audited unmute. The pending
  punishment reference remained a plain, copyable UUID. Own staff-command logs
  contained redacted case arguments, while vanilla command logging remained independent.
- All three RTP destinations and admin module disable/enable. Each destination
  emitted the configured 5/4/3/2/1 title sequence. Request-to-arrival observations
  were 6.486s Overworld, 9.320s Nether, 9.174s End, including warm-up. These are local
  functional observations, not capacity benchmarks.
- Balance, all six native workstations, home creation/teleport/removal.
- Presentation protocol checks: leaderboard ordering/layout/paging, shift-click
  rejection, abbreviated money, chat fallback, announcement/countdown/cancel,
  all setup module pages, six non-OP denials and 14 configured sound packets.
- A four-diamond sale produced exactly one $400 credit under two rapid requests;
  one was rejected as already processing. Two $123.45 transfers preserved exact
  balances; an audited $400 withdrawal restored the test fixture's starting balance.
  SQLite contains one COMPLETE sale and the expected DEPOSIT, two TRANSFER and
  WITHDRAW records in that test window, all successful.
- A fresh JVM verified the closed case, evidence and six audit events created by
  the final JAR, plus saved kit metadata/tier and expected balances. The economy
  and moderation SQLite databases both returned `integrity_check=ok`.

The first final boot settled with zero active teleports, retained chunks and queued
writes. No plugin exceptions/ownership errors were found in its completed flows.
Observed save latency included a 531ms profile-save maximum and a 122ms moderation
operation maximum on this constrained desktop. No large-network speed claim is made.
The first two final boots stopped normally with exit code 0 and complete saves.

Evidence (`tools/acceptance/`, copied privately for retention):

- `moderation-diagnostics-25580-1790145321000.jsonl`
- `economy-ledger-25580-1790145334105.jsonl`
- `rtp-admin-25580-1790145364289.jsonl`
- `runtime-smoke-25580-1790145416954.jsonl`
- `presentation-25580-1790145448178.jsonl`
- `persistence-25580-1790145485824.jsonl`
- After real restart: `moderation-diagnostics-25580-1790145646353.jsonl`,
  `persistence-25580-1790145662530.jsonl`.
- Server logs: `private/build-20260922-cases/native/folia-final-boot-1.log`,
  `folia-final-boot-2.log.gz`.

A later boot intended to check an active 30-minute mute was interrupted between
conversation sessions; that mute expired before testing resumed. Its startup log
is retained as `folia-interrupted-boot-3.log`, but it is **not** counted as active-mute
restart enforcement or clean-shutdown evidence. Earlier discovery runs and harness
corrections are also retained separately, not counted as final-artifact passes.

A replacement active-mute test subsequently **passed**: a one-day mute was committed
on the fourth boot, then enforced after a clean stop and fresh fifth JVM. Chat was
rejected with its persisted reason; staff revoked it and the revocation was audited.
Both replacement boots stopped normally. Evidence:
`moderation-diagnostics-25580-1790165564870.jsonl`,
`moderation-diagnostics-25580-1790165711608.jsonl`,
`folia-final-boot-4.log` and `folia-final-boot-5.log` in the private evidence folder.

### Paper 1.21.11 build 132 (`c5eb079`)

Passed on the same final artifact:

- A legacy YAML economy with 11 accounts imported atomically into
  `data/economy.yml.sqlite`. Every imported balance matched, including DXAudit's
  $2,500 and ten ranking accounts. The original and migration backup were
  byte-for-byte identical (SHA-256
  `cb83f48fb449608e1646474ef8e61ebc8450876c99f1506b134f0fb677c9237f`).
  A second boot reused SQLite without another import or backup; the original YAML
  remained unchanged. The legacy-backend warning is intentional upgrade guidance.
- The complete case/diagnostic acceptance flow, non-OP denials, temporary mute,
  chat enforcement and audited revocation passed, as on Folia.
- All three RTP destinations passed with 5/4/3/2/1 title countdowns; observed
  request-to-arrival times were 5.817s Overworld, 8.622s Nether and 9.747s End.
  Admin disable/enable, six workstations, home save/teleport/remove, presentation
  checks and 14 sound packets passed. These do not constitute rendered-client QA.
- After a real stop and fresh JVM, a still-active one-day test mute continued to
  reject chat with the original reason. Staff then revoked it successfully. SQL
  confirms ISSUE and REVOKE audit events and no remaining active test punishment.
- The closed case, evidence, all six case events, balances and custom kit metadata/
  upgrade survived the same restart. Economy and moderation integrity checks were
  both `ok`. Both final Paper boots stopped normally with exit code 0.

Both shutdown diagnostics showed zero active teleports, retained chunks and queued
writes. No plugin exceptions or ownership errors were found in the completed flows.
On the second boot, the observed profile-save maximum was 351.90ms; this is a local
functional run, not a performance/capacity benchmark. Fixture offline-mode warnings,
upstream version notices and spark's Windows Java-profiler fallback are recorded.

Evidence (`tools/acceptance/`, retained privately):

- `persistence-25579-1790164977229.jsonl`
- `moderation-diagnostics-25579-1790164989447.jsonl`
- `rtp-admin-25579-1790165008884.jsonl`
- `runtime-smoke-25579-1790165048916.jsonl`
- `presentation-25579-1790165075349.jsonl`
- Mute preparation: `moderation-diagnostics-25579-1790165106764.jsonl`.
- After restart: `moderation-diagnostics-25579-1790165372179.jsonl`,
  `moderation-diagnostics-25579-1790165396032.jsonl`,
  `persistence-25579-1790165414515.jsonl`.
- Server logs: `private/build-20260922-cases/native/paper-final-boot-1.log`
  and `paper-final-boot-2.log`.

## Boundaries that remain

- External Vault providers do not expose a universal idempotent transaction API.
  External-provider payments/sales are not certified crash-atomic. Native inventory
  saves and SQL also cannot form one transaction; uncertain sale states require the
  documented review workflow, not automatic replay or a promise of zero loss/duplication.
- Multi-file YAML crash recovery remains incomplete. Locations/profiles still use YAML.
- Case audit chat displays the latest 20 events (all remain stored); older-event UI
  paging, a full case GUI, automatic case-to-punishment linkage and a durable Discord
  notification outbox are not implemented. Closing a case does not revoke punishment.
- Moderation caches retained punishment history. No million-case capacity or
  long-duration memory-stability claim is supported by this run.
- Snapshot authorization cannot atomically coordinate an external LuckPerms change
  with a database commit. Real contextual permission-provider tests remain necessary.
- Deliberate [Folia restrictions](FOLIA.md) still apply. Spigot's compatibility path
  cannot offer Paper's asynchronous chunk API.
- The complete Folia/Paper/Purpur/Spigot 1.21.11–26.2 feature matrix, every command,
  every punishment flow, external Vault/LuckPerms/Discord/PostgreSQL, rendered visuals,
  listened audio, forced native-sale disconnects and large-network profiling remain
  uncertified on this artifact. Historical results are not silently carried forward.
- Earlier feature gaps such as maintenance/IP bans, `/tpaauto`, dedicated persistent
  walk/fly speeds, `/clearhistory` and kit command rewards are not completed here.

Obfuscation increases reverse-engineering effort but cannot prevent Java decompilation
or force AI tools to demand a PIN. No hidden unlock service, PIN-based security claim,
or remote control was added. Passing tests cannot prove zero security defects,
backdoors or memory leaks.

## Ratings and next release gates

These are engineering judgments about the current implementation and evidence,
not measured guarantees or a claim that all requested features are finished.

| Area | Rating / 10 | Main reason it is not higher |
|---|---:|---|
| RTP and teleport reliability | 8 | Three-dimension checks pass on both fixtures; broader terrain/load matrix remains |
| Permissions and owner diagnostics | 8 | Clear nodes and owner-thread checks; real contextual LuckPerms changes unverified |
| Configuration and documentation | 8 | Validated YAML, named banners and guides; every owner workflow not manually exercised |
| Built-in economy and recovery | 7 | SQL ledger/migration and rapid-sale checks; native inventory and SQL are not one transaction |
| Punishment durability | 7.5 | Commit-before-ack and crash tests; local history cache and external authorization boundaries remain |
| Case workflow | 7 | Durable revisions/audit; chat UI, manual punishment linkage and best-effort Discord |
| Visual presentation | 7 | Configurable palette/small caps and protocol checks; no rendered-client or listening signoff |
| Automated verification | 7 | 468 passing tests, but 49.3% line coverage and incomplete end-to-end fault coverage |
| Performance/network scale evidence | 6 | Bounded work and useful counters; no representative large-network benchmark or long memory soak |
| Platform/version acceptance | 5 | Exact artifact exercised on Paper/Folia 1.21.11, not the full requested cross-platform range |
| Security assurance | 6.5 | Permission/privacy checks and defensive writes; no independent penetration audit or zero-defect proof |

**Overall production readiness: 6.5/10 — improved, still a development release.**
This is risk-weighted, not an arithmetic average. The next priorities are external
economy reconciliation and native crash-at-sale tests, multi-file recovery, real
permission-provider revocation tests, then the platform matrix and representative
load/visual acceptance. Do not increase the rating merely because the build succeeds.
