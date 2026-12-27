# Repeatable runtime and storage checks

For the latest recorded 0.2.11 ten-minute Folia workload and full-window JFR observations,
see [October 15 reliability checkpoint](DEVELOPMENT_VERIFICATION_2026-10-15_RELIABILITY.md).
It passed 1,192 commands on both workers with exact acknowledgement counts. The
recording is whole-JVM, not plugin-only, long-duration or large-network acceptance.
For the historical 0.2.10 five-minute workload and partial-window JFR observations,
see [October 14 checkpoint](DEVELOPMENT_VERIFICATION_2026-10-14_GATES.md).
It used four existing OP test accounts and a concurrent non-OP denial client, not
the permission setup below. Its 596 commands and scoped real LuckPerms tests are
separate from these historical results; neither is large-network/leak certification.

The recorded results below are historical September 4 observations. The September 8 artifact and its new regression/acceptance results are documented separately in [AUDIT_REPORT.md](AUDIT_REPORT.md).

These are small **functional acceptance runs**, not a player-capacity benchmark or a no-leaks certificate.
They use loopback-only disposable worlds, offline test identities, empty operator lists and explicit LuckPerms
grants. Never turn a public server into offline mode to reproduce them. Do not run the balance-reset commands
against real accounts. Dates/times below are 4 September 2026, Africa/Windhoek (UTC+02:00).

## Fixture and harness

- Folia 1.21.11 build 14; Java 21.0.12.1; Windows 11; `-Xms512M -Xmx1G`.
- Shared development laptop: Intel i7-1165G7, four physical/eight logical cores. Not dedicated server hardware.
- EssentialsDX 0.1.0-SNAPSHOT hardening JAR, VaultUnlocked 2.20.2, LuckPerms 5.5.81.
- `server-ip=127.0.0.1`, `server-port=25580`, `online-mode=false`, `max-players=8`, `allow-flight=true`.
- EssentialsDX `storage.yml`: `backend: SQLITE`. Default small-caps messages, default abuse limits.
- Four protocol clients, no movement or chunk generation during the timed workload; existing separated areas.
- First run: Folia automatic worker count selected one thread. Second run explicitly sets
  `threaded-regions.threads: 2` in `config/paper-global.yml` and restarts the disposable server.

The committed harness is `tools/acceptance/multi-region.cjs`. In that folder:

```powershell
npm ci --ignore-scripts
node multi-region.cjs 25580 300
```

The client only connects to localhost ports 25579/25580. It joins DXRegion0 through DXRegion3 five seconds apart
to respect the server's login throttle. Wait for `ALL_READY`. In the **fixture console**, for each test identity:

```text
lp user DXRegion0 permission set essentialsdx.command.balance true
lp user DXRegion0 permission set essentialsdx.command.pay true
lp user DXRegion0 permission set essentialsdx.command.heal true
eco set DXRegion0 100
```

Repeat for DXRegion1, DXRegion2 and DXRegion3. Place them in separate loaded areas near x=0/2000/4000/6000, z=0
using the fixture's teleport command. The recorded tests used safe elevated positions in their test worlds.
Do not use operators or broad permission wildcards. Confirm each test balance is 100, then enter `start` in the
client terminal. The harness refuses to start until all clients are ready and every pair is at least 512 blocks
apart. The two-second rounds cycle balance reads, one-unit payments to the next identity, and self-heal.

Every event is saved locally as `soak-25580-<timestamp>.jsonl`; console output omits high-volume message events.
After `RESULT`, run:

```powershell
node analyze-soak.cjs <soak-file.jsonl> <fixture-server.log>
```

The analyzer checks every expected reply under the bundled small-caps message templates, unexpected messages,
early disconnects, command counts and observed region-worker names. It is intentionally strict: custom messages
need a corresponding analyzer change. Final `balance DXRegion0` through `balance DXRegion3` console checks must
each return 100; the conserved total is 400. Stop the fixture normally and verify persistence on restart.

## Recorded results

### Automatic one-worker baseline, 17:21:05–17:26:05

- Duration 300.578 seconds; 149 rounds; **596 commands**: 200 balance, 200 pay, 196 heal.
- Exactly 200 balance replies, 200 payer replies, 200 recipient replies and 196 heal replies.
- All four remained ready until the end; zero client errors, unexpected replies or early disconnects.
- Final console balances: 100/100/100/100. No EssentialsDX exception or region-thread violation in this run.
- Initial positions: (-8.5,169,3.5), (2000.5,200,0.5), (4000.5,200,0.5), (6000.5,200,0.5).
- Logs showed region worker #0 only. Geographic separation alone does not prove multi-worker execution.
- Post-run diagnostics (whole server session, not only the timed interval): 407 SQL operations, average 2.38ms,
  maximum 80.00ms, zero failures/queued operations; eight profile saves averaged 62.88ms, maximum 145.01ms.
  The 590 MB heap figure is **the whole JVM**, including server/worlds/dependencies, not EssentialsDX memory.

Two aborted preflights (login throttle/full fixture capacity) did not enter the timed workload and are excluded.

### Explicit two-worker run, 17:30:49–17:35:50

- Duration 300.816 seconds; another **596 commands** with the same 200/200/196 command and matching reply counts.
- All four clients remained ready; zero errors, unexpected replies or early disconnects. The analyzer passed.
- Server logs recorded command execution on **both region scheduler threads #0 and #1**. X/Z positions matched
  the baseline; the three remote clients rejoined at y=196.079996 rather than 200.
- Final balances were again 100/100/100/100; the combined two timed runs completed **1,192 commands**.
- Post-run session diagnostics: 412 SQL operations, average 3.12ms, maximum 80.71ms, zero failures/queued writes;
  six profile saves averaged 133.93ms, maximum 237.76ms, five above the 100ms slow-operation threshold.
  The profile-save outliers are reported, not hidden behind the SQL average. Whole-JVM heap was 391 MB.
- No EssentialsDX exception or region-thread violation appeared. Shutdown halted the scheduler, closed the SQL
  pool and saved world/player data successfully. Expected offline-mode/example-salt warnings remained.
- JFR recorded 330 seconds: 4,442 execution samples, 15,696 native-method samples and 320 CPU samples.
  Mean JVM CPU (user + system, normalized across this machine's processors) was 8.22%; this includes all server
  plugins and idle margins and must not be used to extrapolate player capacity or plugin-only CPU.
- JFR recorded 24 garbage collections, 437.74ms summed pauses and a 107.47ms maximum pause for the whole JVM.
  This is not a no-stall result; profiling/laptop I/O and other server work are part of this fixture.

Local evidence remains under `.runtime-tests/`: the two JSONL names are `soak-25580-1788535206139.jsonl` and
`soak-25580-1788535811311.jsonl` in `client/`; the JFR is `folia-1.21.11/two-worker-soak.jfr`.
The JFR SHA-256 is `bc246244d78dd31c7c2bb0ac042b73357ac18306d1772f7c3ade19a28e3c88fb`.
These raw files are intentionally not committed or bundled into the plugin; JFR can contain machine/process
details, so review it before sharing. The built plugin SHA-256 is
`0c80b92afa88a6b0a9d7d411eb62b3a4255e65846de096bd9a5423a33163100c`.

### Sale checkpoint and restart

On Folia, giving DXTest four ordinary diamonds followed by `/sellall` removed four items and credited exactly
400 once. `/edx storage pending` returned zero. The 400 balance survived the subsequent clean restart.
Paper 1.21.11 separately exercised the same four-diamond sale, with a 500 final balance surviving restart.
These are normal completion checks, not proof that every hardware power-loss point is safe.

## Profiling procedure

The second run records a **local** Java Flight Recorder profile, without uploading server data:

```text
jcmd <verified-fixture-java-pid> JFR.start name=EDXFoliaSoak settings=profile duration=330s filename=<absolute-local-path>/two-worker-soak.jfr
jfr summary <absolute-local-path>/two-worker-soak.jfr
```

Check the PID and command line before attaching: it must be the disposable Folia JVM. Start the workload after
recording begins. A 330-second recording includes setup/idle margins around the five-minute workload. Profiling
adds overhead. Neither JFR samples nor process heap can directly establish retained EssentialsDX-only memory.
For production-sized release qualification, repeat with representative worlds/plugins, more users, load ramps,
long idle/reconnect cycles and a locally reviewed spark/JFR profile. No public spark report is claimed here.

## Database and race regression suite

The full build completed **97 tests, zero failures/errors/skips**, including real PostgreSQL 17.11-3 on loopback.
SQLite covers concurrent balance conservation, exact values, reopen/idempotence, payload conflicts, safe imports,
sale-state transitions and verified backup restoration. Sale regression tests include disconnect before debit,
permission changes, rapid re-entry, changed prices, native-save failure and rejected credit.

PostgreSQL uses two independent pools: 200 attempted transfers, exactly 100 successful without overdraft,
cross-pool UUID replay exactly once and exact balances after reopen. A custom-format `pg_dump` restored into a
separate database verified 201 transaction records and balances 12.12345678 and 100.

To enable the opt-in PostgreSQL integration test, create a **disposable test database** named `edx_test`, user
`edxtest`, on loopback port 55439. The isolated fixture uses passwordless trust for localhost only, never a public
interface. Set `EDX_TEST_POSTGRES_URL=jdbc:postgresql://127.0.0.1:55439/edx_test` before running Gradle. Other hosts,
ports and database names are deliberately refused/skipped. It creates uniquely prefixed test schemas and leaves
them for inspection; it is not a production migration command.
Without that variable the integration test is skipped, so a default local test count must not be presented as
real PostgreSQL verification. See [storage and recovery](STORAGE_RECOVERY.md) for operational boundaries.

## Still unverified

Large-network capacity, thousands of concurrent players, long-term retained-memory growth, every RTP terrain,
all inventory recipes/components, every external Vault provider, hardware power loss, PostgreSQL partitions,
Spigot/CraftBukkit runtime, final 26.3, and every 26.x command path remain release gates. Native protocol packets
do not substitute for rendered-client visual/audio QA. Safe Folia restrictions remain in [FOLIA.md](FOLIA.md).
