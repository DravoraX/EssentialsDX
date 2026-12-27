# 0.2.5 profile checkpoints — October 5, 2026

Status: scoped acceptance complete. Packaged development checkpoint:
`dist/development-20261005-profiles/EssentialsDX-0.2.5.jar`.

## Change

`storage.yml` now controls `profiles.checkpoint-seconds` (default 60, range
10–300, restart required). Active session playtime and last-seen are included in
periodic asynchronous profile snapshots. The timer queues at most one writer and
retries dirty profiles after a failed/rejected write without needing another
player action. Repeated joins no longer reset an uncheckpointed session clock.
The snapshot takes each player's profile/session pair under a short lock instead
of holding a mutation lock while traversing the full profile cache.
Shutdown cancels the timer and flushes the remaining sessions.

## Evidence

- Final exact candidate full Gradle `test --fail-fast verifyObfuscatedJar --offline --no-daemon`:
  622 total, 621 passed, one optional PostgreSQL integration skip, zero
  failures/errors. 233 implementation classes renamed; resources/notices kept;
  no source/mapping inside the JAR.
- New tests cover coalescing, offline retries, scheduling rejection, cancellation
  failure, interval validation, duplicate joins, double-counting and two child
  JVM abrupt exits before normal shutdown (active and already quit).
- Source/build mirror: zero hash mismatches. Independent public API consumer
  compiled against the exact obfuscated candidate.
- Final candidate private JAR: 15,674,385 bytes; SHA-256
  `3d0d852dc30ee419aacabe3967f271a5a8b2d5b79dd18d16bf1496db9722c37d`.
- The final run took 4m22s and produced 100 XML test suites.
- An earlier candidate passed native Paper/Folia 1.21.11 online checkpoint
  checks, with the player still connected when playtime advanced on disk.
  Its evidence and exact JAR are preserved separately in the private folder.
  Final candidate native online checks passed:
  - Folia 1.21.11 build 14 / VaultUnlocked 2.20.1: saved playtime increased
    40,034 ms while DXAudit remained online. Doctor HEALTHY; three profile
    saves, zero queued/failed, clean shutdown and no ERROR/Exception log matches.
  - Paper 1.21.11 build 132 / original Vault 1.7.3-b131: saved playtime
    increased 49,433 ms while DXAudit remained online. Doctor HEALTHY; three
    profile saves, zero queued/failed, clean shutdown and no ERROR/Exception.
- Both disposable servers stopped. Post-stop SQL integrity passed: Paper seven
  completed sales/seven matching credits, Folia nine/nine, zero pending sales,
  both fixture balances 1000.00 and persisted seller inventory empty. Those
  are regressions on existing fixture state, not an external-provider test.
- Final test XML, source snapshot, mapping and native logs are preserved under
  `private/build-20261005-profiles/`; no private source/mapping/test helper is in
  the public JAR.

## Limits

An abrupt exit can still lose playtime since the last successful checkpoint;
disk failures can extend that interval. Ordinary nickname changes are still
acknowledged before their profile snapshot commits. Legacy location APIs,
inventory/SQL recovery, external economy providers, Spigot fresh RTP and the
full version/integration/load/visual acceptance matrix remain open. This is not
a production certification or a network-wide profile database.
