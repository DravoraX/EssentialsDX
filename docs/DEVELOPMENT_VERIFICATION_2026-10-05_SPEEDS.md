# 0.2.7 persistent speeds — October 5, 2026

Status: scoped speed acceptance complete; development checkpoint, not production
certification. Artifact: `dist/development-20261005-speeds/EssentialsDX-0.2.7.jar`.

## Change

Independent `/walkspeed` and `/flyspeed` preferences use a local SQLite ledger.
`/speed` retains its existing walking/flying selection. Selected preferences
commit off-thread before runtime application or success feedback. The writer
admits one change rather than building an unbounded queue; join reads are cached.
An uncertain commit pauses further writes until restart/review.

Separate base and `.others` permissions are rechecked after saving. Join restores
only authorized saved modes on the player's owner. Unauthorized saved modes
reset their native Minecraft ability speed to the capped default: skipping our
restore alone would leave Minecraft's own persisted speed in place. These commands
never grant flight or change game mode. `reset` removes only the selected mode.

The explained/bannered `modules/utility/speeds.yml` controls persistence, join
restoration, permission requirements and level caps. Help tiles, permission
inspector and doctor/debug diagnostics include the new commands/storage.

## Automated and packaging evidence

- Full final Gradle `test --fail-fast verifyObfuscatedJar --offline --no-daemon`:
  653 tests in 103 XML suites; 652 passed, one optional PostgreSQL integration
  skipped, zero failures/errors. Run took 3m29s.
- New tests cover independent save/reset, reopen, bounded admission, SQL rejection,
  exclusive ownership, corrupt schema/levels/UUIDs and missing database with
  recovery sidecars. Two child-JVM abrupt-exit tests preserve acknowledged save
  and reset without normal close. Command tests cover failed saves, permission
  revocation, stale completions, caps, disabled settings and owner-thread targeting.
- 239 implementation classes renamed. Independent API consumer compilation
  passed against the exact final obfuscated JAR; no source or private mapping is
  packaged. Production source/build mirror hashes matched.
- JAR: 15,697,529 bytes; SHA-256
  `774efeb402f76979f05ed6b61a74a22309464f81b88a303bea3f41bc7c03cc9b`.

## Exact-artifact native speed evidence

All fixtures used Java 21.0.12.1 and Minecraft protocol clients, not a rendered
Minecraft client. Existing OP/non-OP test identities were used without granting
new privileges. Each ran write/reconnect, clean shutdown, full restart, restore
and independent resets against this exact JAR:

| Fixture | Speed write/permissions | Full restart/reset | Doctor |
|---|---|---|---|
| Folia 1.21.11 build 14; VaultUnlocked 2.20.1 | Passed, separate-world owners | Passed | HEALTHY |
| Paper 1.21.11 build 132; Vault 1.7.3-b131 | Passed | Passed | HEALTHY |
| Purpur 1.21.11 build 2568; no Vault | Passed | Passed | Existing test salt warning |
| Spigot 1.21.11 build 4598; no Vault | Passed | Passed | Existing test salt warning |

Checks included native ability packets, SQL commit before success messages,
invalid levels, independent other-player changes, non-OP denial, inspector nodes,
no flight grants, unauthorized native-speed reset and reconnect restoration.
Each final speed database passed integrity checking, schema version 1 and zero
remaining preference rows after resets. Save diagnostics showed zero queued/failed
speed writes. Purpur/Spigot's unchanged unsafe IP-hash salt was not hidden or
changed to make diagnostics green. Their server reports CraftBukkit internally;
the fixture build identity above distinguishes Spigot from standalone CraftBukkit.

Paper/Folia also passed native built-in sales, duplicate-command denial and exact
123.45 payments in both directions. With the servers stopped, SQL credits matched
all COMPLETE sales (Paper 10; Folia 12), pending count was zero, both test balances
were 1000.00 and the seller's saved native inventory was empty. These counts
include retained earlier fixture history, not ten/twelve newly executed sales.
Vault/VaultUnlocked were bridges to EssentialsDX's built-in economy here, not
external balance providers.

An initial Spigot client attempt ran before startup completed and failed to connect;
no command ran in that attempt. It is retained with the evidence. The harness now
fails promptly when login disconnects; the subsequent ready-server write/restart
runs above passed. A test-runner continuation was recovered from archived progress;
completed runs were not silently repeated or counted as missing.

Source, mapping, XML, earlier JARs and native logs/JSONL are private under
`private/build-20261005-speeds/`. Older public checkpoints remain unchanged.

## Native acknowledged-sale/payment process crashes

The exact JAR additionally passed `native-sale-crash.cjs` on both Paper and Folia
1.21.11. A real protocol player remained connected after an acknowledged 123.45
payment and four-diamond sale worth 400.00. Only the verified disposable fixture
Java PID was force-stopped, without plugin disable or a clean player logout.
The observed disconnect was approximately 31–36 seconds after sale acknowledgement;
this is not instantaneous fault injection into an intermediate checkpoint.

Before restarting, read-only checks found intact SQL, exactly the recorded credit
and payment, no unresolved sale and empty saved native inventory. After restart,
both players saw the acknowledged balances (1276.55/1123.45); sold items did not
return and neither transaction replayed on login. Cleanup restored both balances
to 1000.00. Final stopped checks matched Paper 11/Folia 13 COMPLETE sales to exact
credit records, with zero pending and empty seller inventory. Both post-crash
servers reported Doctor HEALTHY, zero queued/failed operations and stopped cleanly.

The intended process exit and protocol socket reset are expected only after
CRASH_READY. No ERROR/Exception/SEVERE server-log matches were found in these
forced/restarted runs or the successful speed runs. Private manifests/JSONL retain
the exact transaction IDs and timestamps; the
[test runbook](../tools/acceptance/NATIVE_SALE_CRASH.md) explains safe repetition.
This strengthens acknowledged-operation evidence without closing the remaining
native inventory/SQL boundary, full-inventory, custom-item or GUI-deposit gates.

## Limits

This is single-server preference storage, not network-synchronized speeds. No live
permission polling: revocation affects subsequent commands/joins, not an immediate
sweep of already-applied speeds. Existing cross-region authorization leases are
not a globally atomic permission-provider transaction. New caps affect subsequent
joins/commands. Configured persistence/restore opt-outs intentionally leave other
plugins and native values alone.

Actual contextual LuckPerms, PostgreSQL, external economy providers, Spigot fresh
RTP, every command/GUI failure path, the full requested 1.21.11–26.2 matrix,
rendered visuals/audio and sustained network/load/memory acceptance remain open.
Obfuscation increases reverse-engineering effort; it cannot prevent decompilation.
See [release gates](RELEASE_GATES.md) and [speed setup](PLAYER_SPEEDS.md).
