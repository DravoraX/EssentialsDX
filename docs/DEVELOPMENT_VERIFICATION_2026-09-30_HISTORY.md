# EssentialsDX 0.2.2 history-archive verification — September 30–October 1, 2026

Scoped native verification completed October 1; this is not a production certificate.
The [0.2.1 checkpoint](DEVELOPMENT_VERIFICATION_2026-09-30_DESTINATIONS.md)
and older artifacts remain unchanged.

## Change scope

Audited `/clearhistory` archives inactive records from ordinary history/warning
views. A one-minute, actor/target/configuration-bound confirmation is required.
Both base and action permissions are checked again with target rank at confirmation.
History changes reject the reviewed snapshot at storage admission. A bounded worker
commits all archive/audit rows in one SQLite transaction before cache publication.
Active restrictions, original punishment audit and escalation history are preserved.
Authorized `/history <player> all` shows retained records and archive metadata.
The review also captures exact eligible IDs, preventing a newly expired punishment
from being added silently between preview and confirmation. This edge case was
found in the October 1 code review and corrected before native deployment.

See [owner workflow and limits](HISTORY_ARCHIVING.md). Archive actions do not
currently send Discord notifications. This is an additive local moderation schema;
older JARs ignore visibility markers and show original history again.

## Automated checks

- Initial focused run: 15 passed, including rollback of a partially attempted
  archive, reload/independent-connection visibility, shutdown rejection, active
  enforcement preservation, changed history and one-use/expiry/capacity reviews.
- First full run: 581 total, 579 passed, one optional PostgreSQL skip and one
  fixture failure. Mockito `when(target.isOp())` invoked the fixture's ownership
  assertion during setup; corrected to `doReturn`, without production code change.
  The original XML/build log remain in private evidence. Added two GUI tests for
  archive-view permission and plain-text audit metadata insertion.
- Final corrected full run completed October 1 in 4m27s: **585 total, 584 passed,
  one optional PostgreSQL integration test skipped, zero failures/errors**.
  Obfuscation verified 233 renamed classes, retained resources/notices and no
  source/private mappings. An independent API consumer compiled against this exact
  obfuscated JAR and Spigot API. All 296 source/resource/test files SHA-match the
  build mirror. The intermediate successful pre-selection run is retained separately;
  it was not deployed. One Gradle task-option placement error ran no tests and was
  corrected before the successful runs.
- The second full run (583 total) retained one fixture failure: a nested Mockito
  getter during `thenReturn` setup. It is now captured before stubbing. The
  October 1 focused repeat passed all 14 archive/service/GUI tests. Two exact-ID
  selection tests were subsequently added and passed in the final full run above.

Exact candidate `EssentialsDX-0.2.2.jar`: 15,672,330 bytes, internal version
`0.2.2-SNAPSHOT`, SHA-256
`39ffe921492de51b0a4bf16938a676c33975a422b9b8f0cc9c4d478df1c58924`.

## Native acceptance

Paper 1.21.11 build 132, Java 21.0.12.1, exact artifact above:

- VaultUnlocked 2.20.1: independent classic Vault consumer passed registration,
  UUID account access, decimal deposit/withdraw, invalid-amount rejection, bank
  denial and world overload. This uses EssentialsDX's built-in balance provider.
- Archive checks passed: OP denied by default, explicit grants, permission loss
  before confirmation, changed-history rejection, exact reviewed IDs across expiry,
  SQL-visible commit before acknowledgement, replay denial, ordinary/audit GUI
  separation and archived-view permission checks.
- Durable destination checks (six), home checks (seven), workstation/runtime smoke,
  reviewed admin module toggles, sale/duplicate-click and decimal payments passed.
- Overworld/Nether/End RTP passed with five-second title countdowns; observed
  end-to-end times were 5.549s / 7.781s / 5.733s, respectively. Each client stayed
  connected for another ten seconds. These are isolated samples, not load results.
- After a clean restart with original Vault 1.7.3-b131, the independent consumer
  and archive checks passed again. Both previously archived records stayed hidden
  from normal history after reload, while the audit view retained them.
- After shutdown: SQLite integrity passed, five archived records across two
  operations retained their original punishment/audit rows and append-only triggers.
  Both economy test accounts were 1000.00, pending sales were zero, and saved native
  seller inventory contained no sold items. Doctor reported HEALTHY. The one
  moderation failed-operation counter is the deliberately rejected stale review.

The original-Vault run emitted a server log-flush warning while unloading the
test helper. Shutdown completed normally and all post-stop checks passed; the log
is retained rather than presenting the run as warning-free.

Folia 1.21.11 build 14, Java 21.0.12.1, two region scheduler workers, exact artifact:

- VaultUnlocked classic-API consumer and the same six native harnesses passed.
- All three RTP destinations completed with five-second titles and another ten
  seconds connected after arrival. Observed command-to-arrival times were 5.900s
  Overworld, 12.782s Nether and 7.672s End. Search/generation time is additional to
  the configured warm-up; these samples are not a maximum-latency guarantee.
- Doctor reported HEALTHY. Settled active teleports, retained teleport chunks,
  async work and queued writes were zero; no failed teleports. One moderation
  rejection was expected from the deliberately stale review. No server
  ERROR/Exception/ownership-violation matches were found in the native batch log.
- Clean-stop archive integrity: two rows/one operation, original audit preserved.
  Moderation retained 16 punishment audit rows and 31 case events. Both economy
  accounts were 1000.00, zero pending sales, and persisted seller inventory empty.

- An additional clean Folia restart repeated the archive checks successfully:
  both previously archived records stayed hidden in normal history. Final stopped
  integrity checks passed with five archive rows/two operations, 19 punishment
  audit rows and 31 case events; economy balances/inventory remained correct.

The disposable helper grants
temporary archive permissions only to the known loopback OP fixture, removes them
on disconnect, and is not included in the EssentialsDX JAR. The test retains
synthetic warnings and archive rows rather than deleting accountability data.

## Reproduction and evidence

Build with Java 21: `./gradlew.bat test --fail-fast verifyObfuscatedJar`. The
recorded build used the pinned offline dependency cache, one Gradle worker and a
768 MB Gradle heap. API-consumer compilation is a separate public-API check.

Native harnesses in `tools/acceptance/` are intentionally restricted to authorized
disposable loopback fixtures. They mutate test accounts/worlds and must not run on
production. Set `EDX_CLIENT_DEPENDENCIES` to their Minecraft client dependency
directory and `EDX_EXPECT_COUNTDOWN=5`; run `history-archive.cjs`,
`durable-destinations.cjs`, `durable-homes.cjs`, `runtime-smoke.cjs`, `rtp-admin.cjs`
and `economy-ledger.cjs` with the fixture port. The archive harness needs the
separate temporary-permission probe; the Vault probe is an independent consumer.
Both helpers are test-only and excluded from distribution.

Run `/edx doctor` and `/edx debug`, stop the server, then use the read-only
`history-archive-state.cjs`, `moderation-outbox-check.cjs` and
`native-economy-state.cjs` scripts under `tools/verification/`. The native clients
inspect packets/menu contents, not rendered graphics or audible sounds.

Private exact-source/mapping, test XML, intermediate failures, final build log,
API consumer and native JSONL/server logs are retained under
`private/build-20260930-history/`. Do not distribute this private evidence folder
as the plugin JAR; it contains source and recovery mappings.

Distributed checkpoint: `dist/development-20261001-history/EssentialsDX-0.2.2.jar`,
with adjacent installation notes and SHA256SUMS. It is a byte-for-byte copy of the
tested candidate above. Both disposable servers were stopped cleanly; test helper
JARs were moved into private evidence, not bundled or left active in the fixtures.

## Remaining boundary

[Release gates](RELEASE_GATES.md) still cover cross-store/external-provider crash
reconciliation, profile durability, Spigot fresh generation, missing features and
the full platform/version/integration/load/visual acceptance matrix. Nothing here
claims zero security defects, universal Folia compatibility or zero memory leaks.
