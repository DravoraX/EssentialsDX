# EssentialsDX 0.2.1 development verification — September 30, 2026

Native verification of the scoped flows below is complete. The
[previous packaged 0.2.0 evidence](DEVELOPMENT_VERIFICATION_2026-09-29_HOMES.md)
and artifact remain unchanged.

## Changes

Built-in warp create/delete and regular/first-spawn commands now share the
save-before-confirmation pipeline with homes. The previous cache remains readable
during disk work. Deletions compare the reviewed destination; all admitted
location changes share a bounded slot. Replies return through the appropriate
entity/global scheduler. Permission checks remain at admission; disconnect does
not cancel an accepted write. Legacy synchronous APIs remain write-behind.

Gradle previously could reuse an old expanded plugin.yml when only the project
version changed. Resource processing now declares version as an input, and the
obfuscation check validates the actual packaged plugin.yml version.

## Verification notes

- Initial focused run: 44 passed, one command test failed because the test retained
  its mocked World only through Bukkit Location's weak reference. The fixture now
  keeps a strong reference; the failure and corrected run remain in the evidence.
- The first full build stopped before completion during the interruption; no
  success result was available when work resumed in the afternoon. Its log was
  preserved. It also had the stale 0.2.0 metadata, so that artifact is not released.
- The fresh full build completed in 9m45s: **568 total, 567 passed, one optional
  PostgreSQL integration test skipped, zero failures/errors**. All four abrupt
  location child-JVM-exit cases passed. Obfuscation verified 230 renamed classes,
  preserved resources/notices and absence of source/private mappings.
- The actual packaged plugin.yml reports `0.2.1-SNAPSHOT`. An independent public
  API consumer compiled against this exact obfuscated JAR and Spigot API. All
  292 source/resource/test files match the build mirror by SHA-256.
- Native checks passed on Paper and Folia 1.21.11, as detailed below.

Candidate `EssentialsDX-0.2.1.jar`: 15,662,455 bytes, SHA-256
`4c3b01f7548e9e0a20ed7c29bc9a3535288ff5daf8a7c81684104aae74a6dca0`.

### Paper 1.21.11 build 132 + Vault 1.7.3-b131

- Independent Vault consumer passed registration, UUID account lookup, $1.23
  deposit/withdrawal, restored $1,000 balance, invalid amounts, unsupported bank
  denial and world balance overload. `/vault-info` identified EssentialsDX.
- Six destination checks passed: create/update/delete warp, regular/first-spawn
  persistence before confirmation, and invalid-name denial. The first harness run
  failed to normalize the fixture's small-caps messages; its log was retained,
  the temporary warp removed through `/delwarp`, and the corrected harness passed.
  No plugin change was made for that test-client issue.
- All seven native home checks passed, including reviewed rename/delete, cancelled
  deletion and rapid clicks. Balance, six workstations and home teleport passed.
- Admin COUNTDOWN disable/enable and all three RTP destinations passed, with
  five-second title sequences and ten seconds connected after each arrival.
  Arrival times including search/warm-up: 5,574 / 7,027 / 5,515 ms (Overworld,
  Nether, End). These are individual fixture samples, not load-test guarantees.
- Doctor HEALTHY; zero active teleports, retained chunks, async tasks or queued
  measured writes. Fourteen location saves averaged 32.16 ms, max 67.49 ms,
  zero failures. One unexpired RTP cooldown was expected.
- Clean shutdown at 14:34:13, exit 0. Post-stop moderation SQLite integrity passed;
  eight punishment audit rows and 18 case events retained, zero Discord notices.
  No ERROR, Exception or ownership-failure matches in the native log.

### Paper 1.21.11 + VaultUnlocked 2.20.1

- Independent classic Vault consumer passed against EssentialsDX again. The
  extended VaultUnlocked economy API is not implemented (reported as `None`).
- Native sale of four diamonds credited $400 once under duplicate requests;
  exact $123.45 payments worked in both directions. Fixture balances restored.
- Clean shutdown at 14:41:05, exit 0. SQL integrity passed, both accounts $1,000,
  no pending sales; saved Minecraft seller inventory empty. Three COMPLETE sales
  include two historical fixture runs. No error/ownership-failure log matches.
- Doctor HEALTHY; SQL transactions averaged 4.81 ms, maximum 60.18 ms (28 calls).

### Folia 1.21.11 build 14 + VaultUnlocked 2.20.1

- Independent Vault consumer, six destination checks, seven home checks, six
  workstations, home teleport, admin COUNTDOWN disable/enable and all three RTP
  destinations passed. Five-second titles and ten seconds connected after each
  arrival were verified. RTP arrival samples including search/warm-up: 6,348 /
  10,124 / 7,468 ms (Overworld/Nether/End), not load-test guarantees.
- Native four-diamond sale credited once under duplicate requests; exact decimal
  payments passed both directions and fixture balances restored to $1,000.
- Doctor HEALTHY; zero active teleports, retained chunks, async tasks or queued
  measured writes. Twelve location saves averaged 28.58 ms, maximum 39.83 ms;
  SQL transactions averaged 5.14 ms, maximum 83.20 ms (31 calls), zero failures.
- Clean shutdown at 14:51:42, exit 0. Moderation integrity passed with 13 punishment
  audit rows and 31 case events retained; no Discord notices pending.
- Post-stop economy SQL integrity passed, both fixture balances $1,000, zero
  pending sales and empty persisted seller inventory. Five COMPLETE sales include
  historical runs. The read-only checker initially used Paper's database filename;
  corrected to Folia's configured `economy.sqlite` and passed. No production
  storage change was needed. No error/ownership-failure matches in the server log.

## External integration scope

The user requested tests with Vault and VaultUnlocked. Downloaded official releases:
[Vault 1.7.3](https://github.com/MilkBowl/Vault/releases/tag/1.7.3) and
[VaultUnlocked 2.20.1](https://github.com/TheNewEconomy/VaultUnlocked/releases/tag/2.20.1).
The latter's SHA-256 matches the GitHub release asset digest.

- Vault SHA-256: `a6b5ed97f43a5cf5bbaf00a7c8cd23c5afc9bd003f849875af8b36e6cf77d01d`.
- VaultUnlocked SHA-256: `4ec21910767a68b2defacb121cffee9840ded8b01abcbff03779fb9ab637296a`.

These are bridges, not external balance stores. The independent disposable probe
tests EssentialsDX through their classic Vault service contract. This does not
certify external money providers, VaultUnlocked's extended multi-currency/async API,
or crash reconciliation. No live account/service is used.
The probe runs database-only calls on a worker: classic Vault calls are synchronous
by contract, so third-party plugins can still block their own tick thread if they
call a SQL-backed provider there. Only one bridge is installed per run, since both
declare the plugin name `Vault`. Original Vault 1.7.3 does not declare Folia support;
it is not patched to bypass Folia's loader restrictions.

Synthetic telemetry is disabled in both fixtures before installing the bridges:
bStats `enabled: false`, FastStats `enabled=false` (the
[documented opt-out](https://faststats.dev/info)), and Vault `update-check: false`.
The test helper requires the disposable loopback port and console invocation;
it is excluded from the EssentialsDX release JAR.

## Release boundary

[Remaining gates](RELEASE_GATES.md) still apply. This increment does not implement
maintenance/IP bans, persistent speeds, audited history clearing, kit command
rewards or the case GUI. It does not resolve cross-store sales recovery, Spigot
fresh generation, profile durability or the full platform/version/visual/load matrix.
