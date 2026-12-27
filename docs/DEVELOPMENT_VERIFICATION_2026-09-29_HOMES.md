# EssentialsDX 0.2.0 development verification — September 29–30, 2026

This increment starts the `0.2.0-SNAPSHOT` development line. A version bump is not
a production certification. Earlier delivered 0.1.0 artifacts and their evidence
remain unchanged.

## Change

Home commands and confirmed GUI create/delete/rename actions now persist their
proposed local YAML snapshot before publishing it or sending success. They retain
reviewed-location checks, home limits, world checks and entity-thread permission
checks. Storage runs off-thread; confirmations return through the entity scheduler.
The previous home remains readable during I/O. Only one location change is admitted
at once; competing writes receive a retryable busy message. Failed/rejected work
does not publish the proposed home. Disconnect does not cancel accepted persistence.
GUI completions do not replace a newer inventory view.

No schema change or automatic data migration is needed. See
[storage semantics and boundaries](STORAGE_RECOVERY.md#home-confirmations-in-020-development-builds).
The legacy public synchronous API and ordinary profiles still have write-behind
semantics. This is a partial closure of the broader player-data durability gate.

## Verification status

The initial focused run passed 33 tests. After moving the full location snapshot
copy off the calling region, the final full build passed **550 tests total: 549
passed, one optional PostgreSQL integration test skipped, zero failures/errors**.
The build completed in 9m23s. Both new abrupt child-JVM-exit tests passed: an
acknowledged home survives, and an unacknowledged queued deletion does not erase it.
Other new tests cover write failure, corrupt originals, rejection, shutdown,
nonblocking readers, stale review, bounds, duplicates, preserved unrelated data
and command acknowledgement ordering.

Obfuscation verification passed: 230 renamed classes, resources/notices retained,
no source or private mapping packaged. The independent public-API consumer compiled
against this exact obfuscated JAR and Spigot API. All 290 source/resource/test files
match the build mirror by SHA-256.

Delivered development artifact: EssentialsDX-0.2.0.jar, internal version `0.2.0-SNAPSHOT`,
15,659,109 bytes. SHA-256:
`e59e94b7850a568a406ad8abd0f8397b0f8f72010c8bfe2cdff9e86a6989d049`.
The same SHA-256 was verified in each disposable fixture before startup.

### Folia 1.21.11 build 14, Java 21.0.12.1

- Seven native home checks passed: command save is on disk before confirmation,
  reviewed rename, rapid confirmations act once, cancelled deletion, confirmed
  deletion, GUI creation and command removal. The harness checks the actual local
  location file after acknowledgement, not just chat text.
- Balance, all six native workstations and home save/teleport/removal passed.
- Admin GUI COUNTDOWN disable/enable passed. Overworld/Nether/End RTP passed with
  five-second title countdowns and ten seconds of connectivity after each arrival.
  Arrival times were 6,317 / 15,398 / 7,900 ms, including warm-up/search. These are
  three samples, not latency guarantees or network-capacity measurements.
- Doctor: HEALTHY. Zero active teleports, retained teleport chunks, pending TPA,
  async tasks and queued measured writes afterward. Seven location writes averaged
  94.90 ms, max 134.86 ms, zero failures; storage remains off region threads.
- No ERROR, Exception or ownership-failure matches in the server log. Clean stop
  exit 0 at 14:24:20 local time. Post-stop SQLite integrity passed; all existing
  13 punishment audit rows and 31 case events remained, with zero Discord notices.

### Paper 1.21.11 build 132, Java 21.0.12.1

On September 29, the same seven native home checks, balance, six workstations,
home teleport/removal and admin module disable/enable checks passed. All three RTP
destinations passed with five-second titles and ten seconds of post-arrival
connectivity. Arrival times including warm-up/search were 5,779 / 11,217 / 5,478 ms
for Overworld / Nether / End. No ERROR, Exception or ownership-failure matches were
found in that server log.

When work resumed September 30, the Paper process/listener was no longer running
and its last log had no shutdown entry. The cause is not established. That log was
preserved; this is not counted as a controlled crash test or a clean shutdown.
The identical JAR restarted successfully. September 30 economy verification used
only the disposable DXRegion2/DXRegion3 accounts, explicitly initialized to $1,000
each. The harness clears only DXRegion2's test inventory.

- The first run stopped at the client-side item-removal assertion. Its persisted
  Minecraft inventory was empty and SQL contained exactly one completed $400 sale.
  The harness did not handle open first-join menus and every inventory-update packet.
  That failure and the original harness were retained, not discarded. The original
  missing packet was not captured, so its precise cause is not established.
- After improving test-client menu handling and inventory tracking, the repeat
  passed: four diamonds removed, exactly one $400 credit, rapid duplicate sale
  rejected, exact $123.45 payments in both directions, and balances restored to
  $1,000. No production-code change was made for the harness issue.
- Post-stop checks confirmed SQLite integrity, two COMPLETE $400 sale records
  (one per run), both balances at $1,000 and an empty persisted seller inventory.
  This is ordinary transaction acceptance, not interrupted-sale reconciliation.
- Doctor was HEALTHY; zero active teleports, retained chunks, pending TPA, async
  tasks and queued measured writes. Thirty measured SQL transactions averaged
  5.48 ms, max 62.26 ms, zero failures. These are small-fixture observations.
- Clean shutdown began at 08:13:44; process exit 0. Moderation SQLite integrity
  passed, preserving eight punishment audit rows and 18 case events. Discord was
  disabled, with zero queued notices and zero delivery/retry/discard counters.
  No ERROR, Exception or ownership-failure matches were found in the server log.

All four disposable test-server ports were stopped before packaging. The native
server logs, original failed economy run, successful repeat and harnesses are
preserved in `private/build-20260929-homes/native/`. Final test XML, build log,
source snapshot, API probe and private obfuscation mapping are archived separately
from the public distribution in `private/build-20260929-homes/`.

These are protocol-client checks, not rendered visual or listened sound acceptance.

## Remaining work

Every unresolved category remains in [release gates](RELEASE_GATES.md), including
Spigot fresh generation, sales/inventory reconciliation, real external-provider
recovery, remaining location/profile durability, maintenance/IP bans, persistent
speeds, audited clear-history, kit command rewards, case GUI, real integrations,
full version/feature coverage and sustained load/rendered-visual/audio acceptance.
Public chat/presence notifications intentionally remain memory-only.

No claim is made of zero possible defects, zero memory leaks, reverse-engineering
prevention, universal platform support, or production readiness.

Readiness assessment: **6.5/10 (engineering judgment, not certification)**. Home
acknowledgement durability is stronger, but unresolved cross-store sale recovery,
Spigot stalls and missing acceptance coverage still block a production claim.
