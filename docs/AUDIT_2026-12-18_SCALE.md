# EssentialsDX scale and compatibility audit

This audit extends the December 15 release-candidate verification. It records
the exact tested builds and the observed limits of the disposable local environment.
The previous audit remains available in [AUDIT_2026-12-15.md](AUDIT_2026-12-15.md).

The local test machine is an Intel Core i7-1165G7 with four physical cores,
eight logical processors and approximately 16 GB RAM. Server processes used
bounded heaps of 768–1,024 MiB and four active processors per worker in the
load fixtures. All player connections were loopback connections from
synthetic test clients against disposable worlds and databases.

## Findings and corrective changes

| Area | Observed or reviewed issue | Change in 0.4.29 |
| --- | --- | --- |
| Statistics menu | The 0.4.28 Standalone run admitted 16 players, but the eight-read cap prevented three of them from receiving the stats menu during the first simultaneous request. | The configurable `maximum-pending-reads` defaults to 128, with a validated range of 1–256 per server or worker and one pending read per viewer. |
| Balance Top | Each concurrent opening could initiate a separate query, and the four-query admission cap was too restrictive for bursts of players. | The menu shares a single in-progress snapshot, with a bounded display budget of 128. The `cache-seconds` setting defaults to five and accepts 0–60. Configuration revisions invalidate cached data. Authorization and inventory ownership are checked again before displaying a result. |
| Regional password file | Windows could not create the symbolic links required by one automated security test. | All six password-file tests ran successfully on Linux, including symbolic-link rejection for the file and its parent directory. |

## Baseline Regional load on 0.4.28

The exact obfuscated Regional JAR ran with two Folia 1.21.11 workers, the supplied
MultiRegionDX 2.0.0-beta.13 worker and router, stock Velocity, PacketEvents,
PostgreSQL, Redis and LuckPerms. All services and clients used disposable
local fixtures. Both workers received ordinary non-operator players.

| Measurement | Result |
| --- | ---: |
| Peak simultaneous players | 24 |
| Completed payments | 480 |
| Completed stats requests | 480 |
| Completed leaderboard opening requests | 480 |
| Completed managed transfers | 16 |
| Seeded accounts for indexed ranking query | 100,000 |
| Indexed query execution | 0.081 ms |
| Stats response p95 | 266 ms |
| Payment response p95 | 265 ms |
| Managed transfer response p95 | 6.32 s |
| Post-disconnect retained ServerPlayer instances | 0 on each worker |

The 16-player and 24-player waves lasted approximately 165 seconds each.
Individual account balances matched the expected balance after each wave.
The 14 fixture assertions passed. Ranking response samples include the test
client's request pacing and are not direct database timings.

| Post-GC live object bytes | Baseline | After wave one | After wave two |
| --- | ---: | ---: | ---: |
| Europe worker | 244,256,192 | 259,370,400 | 256,925,520 |
| South Africa worker | 247,177,720 | 261,859,672 | 262,562,536 |
| Velocity | 52,394,624 | 56,198,584 | 55,522,408 |

These measurements include the entire server JVM and its installed plugins.
Two load waves are insufficient to establish a long-duration retention slope or
the capacity of a production network.

The baseline Regional SHA-256 is
`40d77308e8c5576a76f29a8e5e6e130ecc392a5314906231d5085cfc619919ba`.
Its evidence is in
the native soak result.
The first 0.4.28 Standalone soak failure is retained in
the Standalone result.

## Shared storage stress

A dedicated test uses the production Regional ledger, transaction service and
striped player-write queues with real PostgreSQL. Four independent worker
pools run 192 account actors. Their ownership authority is simulated at the
private API boundary. The storage classes used in this run are identical to
the previous verified build and have no source changes in 0.4.29.

The test passed 40 payment waves, 192 replays and 24 ownership handoffs.
It verified every account balance, the exact number of unique committed
transactions, the total transaction amount and rejection of writes by the
former owners. A separate single-transaction replay was checked before the
remaining replays so that a net-zero workload could not hide a duplicate debit.

The measured operation phase ran in 18.711 seconds and committed 7,680 payments.
This includes simulated concurrent accounts and real database transactions.
It does not establish simultaneous Minecraft client capacity for four physical
workers. See [the test source](../src/test/java/com/dravorax/essentialsdx/regional/RegionalScalePostgresTest.java)
and its successful execution.

The Linux security test run
completed six tests without skips or failures. It used an independently verified
Java 21 runtime and an isolated Linux temporary directory.

## Available release families

The official Minecraft release catalog contains 1.21.11, 26.1, 26.1.1,
26.1.2 and 26.2 in the target range. Each server implementation has its own
published versions and builds. The 26.1.1 upstream patch was client-only,
and Spigot's 26.1-series build aliases point to the same updated server build
in the official version service.

Sources include [Minecraft 26.2](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-2),
[Paper's downloads service](https://docs.papermc.io/misc/downloads-service/),
[Purpur's downloads API](https://purpurmc.org/docs/purpur/) and
[Spigot BuildTools](https://www.spigotmc.org/wiki/buildtools/).

Regional requires the MultiRegionDX worker dependency and its supported server
platforms. The Standalone distribution is the edition for native Spigot.

## Baseline compatibility on 0.4.28

| Server | 1.21.11 | 26.1.1 | 26.1.2 | 26.2 |
| --- | --- | --- | --- | --- |
| Paper | Prior native GUI suite | 12 assertions | 12 assertions | Prior seven console assertions |
| Folia | Prior native GUI suite and Regional load | No published build | 12 assertions | Prior seven console assertions |
| Purpur | Prior native GUI suite | No published build | 12 assertions | Seven console assertions |
| Spigot | Prior native GUI suite | Updated 26.1-series server build | Official BuildTools build and 12 assertions | Official BuildTools build and seven console assertions |

The 12-assertion checks opened five actual native inventory menus on the
server version, in addition to starting the exact JAR, changing time,
reviewing and applying configuration, and checking command routing and logs.
The 26.2 cases used console commands because the protocol client available for
this fixture has no 26.2 data definition.

## Corrected 0.4.29 load results

The exact 0.4.29 Standalone JAR SHA-256 was
`e2037de41723fc30517228636b1bb2ac842133b863bec5ce252d14e7b72e9fac`.
Both repeat runs on Folia 1.21.11 passed all seven assertions.

| Per run | Result |
| --- | ---: |
| Peak simultaneous Minecraft clients | 32 |
| Successful payments | 576 |
| Completed rankings, stats and Balance Top menus | 1,728 |
| Accounts with verified final balances | 48 |
| Retained ServerPlayer objects after each idle interval | 0 |

In the sequential repeat, the whole-server live-object measurement went from
253,356,480 bytes at baseline to 266,012,696 after wave one and 266,633,064 after
wave two. The p95 responses were 159 ms for rankings, 241 ms for stats,
235 ms for Balance Top and 386 ms for payments. These are loopback end-to-end
timings on a local development computer. The first retry ran alongside server
build work and showed higher payment latency. See the
first run
and repeat run.

The subsequent 0.4.29 version sweep initially timed out opening an asynchronous
ranking after immediately sending a previous menu's close packet on three
runtime combinations. Repeating the same menu actions with normal client
close pacing and an inventory event probe passed on Spigot and Purpur 1.21.11
and Spigot 26.1.2. The probe confirmed that the open inventory and its menu
holder retained the correct identity. The plugin continues to respect a viewer
who closes their menu before an asynchronous result arrives.

The 0.4.29 Regional mixed Paper/Purpur 1.21.11 fixture passed the 16-player
wave, including 192 payments and eight transfers. The 24-player wave was
rejected by a fixture error that registered a capacity of ten for each region.
The retry uses an explicitly configured larger capacity.

The exact Regional candidate also started on the stable Folia/Purpur 26.1.2
and Purpur/Paper 26.2 pairs. MultiRegionDX rejected the available Paper 26.1.1
alpha and Folia 26.2 beta server builds. The official build catalogs retrieved
for this audit contained 23 alpha Paper builds for 26.1.1 and six beta Folia
builds for 26.2, with no stable build for either combination.
EssentialsDX 0.4.30 adds a dependency-enabled check and avoids loading
unavailable private API method references on early shutdown.

## Candidate 0.4.30 artifact changes

Both package verifiers passed. The focused suite ran 30 cases with 29 passes
and one Windows symbolic-link setup skip that the earlier Linux run covered.
An entry-by-entry comparison with 0.4.29 found the same 2,968 entries in each
edition. The only byte changes are the Regional entry-point class,
`plugin.yml`, and the manifest. All Standalone gameplay, ranking and storage
classes and configurations are byte-identical. The Velocity add-on changed
only its version descriptor.

See artifact identities and
the entry comparison.

## Final Regional Folia 1.21.11 load

The exact SHA-256
`944a42359b225b725892b20d7789602be14d4b0c9eca1147e212417bee3a5d6d`
completed the same two-worker fixture with 16 and 24 concurrent clients.
There were 480 successful payments, 16 cross-worker handoffs and 480 completed
opens each of the rankings, Stats and Balance Top menus. Both waves verified
the expected balance of every participant. The ranking index query on 100,000
synthetic accounts took 0.088 ms. The two gameplay waves each lasted about
170 seconds, followed by disconnect and collection intervals.

| Metric | p95 |
| --- | ---: |
| Rankings | 265 ms |
| Stats | 270 ms |
| Balance Top | 300 ms |
| Payment | 266 ms |
| Managed handoff | 7.66 s |

| Post-GC live bytes | Baseline | After 16 players | After 24 players |
| --- | ---: | ---: | ---: |
| Europe worker | 247,255,784 | 259,548,880 | 257,152,416 |
| South Africa worker | 246,478,080 | 259,538,112 | 257,069,992 |
| Proxy | 52,572,696 | 56,151,512 | 55,468,784 |

All three samples on each worker recorded zero retained ServerPlayer instances.
The local fixture experienced Redis/heartbeat warnings during startup and
subsequently completed the workload. An earlier mixed-worker attempt using
the WSL process-per-connection relay reported a disconnected destination
and correctly refused managed travel during the infrastructure failure.
The subsequent fixtures use a private TCP relay verified locally to avoid that
test-environment overhead.

## Full 0.4.30 regression and version matrix

The final source regression executed 1,902 cases across 213 suites, including
23 PostgreSQL suites and 490 command-installation/routing/permission checks.
It reported 1,901 passes, zero failures and one Windows symbolic-link setup
skip. The Linux run passed that same symlink case. The four-pool PostgreSQL
scale test also passed again in the final regression, completing its measured
operation phase in 11.849 seconds with the 192-account workload.

Both artifacts contain 123 canonical commands. The Regional descriptor exposes
every Standalone label plus `/echest`. All 123 base permissions in each edition
default to either operator or false. The exact command/permission inventory is
[available here](COMMAND_AUDIT_0_4_30.md).

The final Standalone JAR passed 172 assertions over 13 actual server builds.
All nine protocol-client-capable cases opened nine native menus each.

| Server | 1.21.11 | 26.1.1 | 26.1.2 | 26.2 |
| --- | --- | --- | --- | --- |
| Paper | Pass, native | Pass, native (alpha build) | Pass, native | Pass, console and official client |
| Folia | Pass, native | No published build | Pass, native | Pass, console (beta build) |
| Purpur | Pass, native | No published build | Pass, native | Pass, console |
| Spigot | Pass, native | Updated 26.1-series server build | Pass, native | Pass, console |

The Regional JAR passed its 18-assertion Folia 1.21.11 load fixture, and
12 assertions apiece on Folia/Purpur 26.1.2 and Purpur/Paper 26.2. On Paper
26.1.1 alpha and Folia 26.2 beta, the actual MultiRegionDX dependency refuses
startup. Four negative assertions on each platform confirmed that the final
EssentialsDX Regional build reports the dependency failure and disables
cleanly without linkage or shutdown errors.

Java 21 was used for 1.21.11, and Java 25 for the 26.x versions. The full
build-specific matrix, JAR hashes and result paths are recorded in
the matrix summary.

## Official Minecraft 26.2 client

An official Mojang 26.2 client with all 5,126 required files verified connected
to the exact 0.4.30 Standalone JAR on Paper. The native game rendered the
inventory and dialog styles. The account's seeded $1,234.56 appeared in Stats,
money rankings and Balance Top. The saved-home inventory right-click opened
the editor, and the dialog edit picker opened the same home's options.

Three actual RTP selections completed in the Overworld, Nether and End.
The native Starter kit preview displayed its items, the confirmation led to
a successful claim, and the client reported 19 delivered items with zero
stacks remaining in the batch. The settings dialog and actual item-based
icons were also inspected. The game's audio engine started successfully.
Listening quality was outside this visual check.

The saved screenshots are in
the 26.2 screenshot folder.
The rendered-client receipt
and client log preserve the verified actions.

## Packaging and security findings

Both final distribution verifiers passed. ProGuard renamed 583 internal
classes and preserved the configured public entry points, YAML resources and
license notices. An independent ZIP-entry review of each distributed JAR found
no embedded Java sources, private directories or obfuscation mapping file.
Source checks also found no embedded earlier-requested PIN strings, process
launch calls or dynamic class-definition calls in the plugin-owned sources.
These are finite static checks alongside the regression and native permission
evidence. They do not establish the impossibility of reverse engineering or
undiscovered security defects.

## Final 48-client mixed-worker workload

The exact 0.4.30 Regional release passed 18 checks on Paper and Purpur 1.21.11
workers connected to the stock MultiRegionDX API 1.5 runtime, Velocity,
Redis over the private TCP relay and PostgreSQL. The fixture ran its
24-client and 48-client waves for 177.95 and 169.51 seconds respectively.
All 72 accounts retained their expected individual balances.

| Measurement | Result |
| --- | ---: |
| Peak connected native protocol clients | 48 |
| Successful payments | 864 |
| Completed managed worker transfers | 32 |
| Completed rankings, Stats and Balance Top opens | 2,592 |
| Ranking index query on 100,000 accounts | 0.067 ms |
| Ranking response p95 | 265 ms |
| Stats response p95 | 339 ms |
| Balance Top response p95 | 592 ms |
| Payment response p95 | 268 ms |
| Managed travel response p95 | 8.68 s |

| Post-GC live bytes | Baseline | After 24 clients | After 48 clients |
| --- | ---: | ---: | ---: |
| Paper worker | 249,486,304 | 267,202,144 | 270,217,928 |
| Purpur worker | 250,605,384 | 272,974,400 | 274,038,504 |
| Velocity | 52,563,488 | 56,232,120 | 55,540,960 |

Each Paper/Purpur worker retained one ServerPlayer instance after each
20-second quiescent interval and the counts remained stable across the two
waves. The Folia fixture returned to zero retained instances on both workers.
The live heap grew by approximately 3.0 MB on Paper and 1.1 MB on Purpur
between the two quiescent measurements, while the proxy measurement fell.
Further long-duration observation would be required to measure retention
over hours or days. The fixture passed its balance checks, thread/linkage
error checks and orderly shutdown checks.

The exact result is available in
the 48-client native workload result.

## Deployment scope

The final two obfuscated plugin JARs and matching Velocity companion have
verified hashes and local acceptance evidence in
`dist/release-0.4.30/verification.json`.
The Regional edition requires the supported MultiRegionDX worker runtime.
Actual production Pterodactyl supervisor restart behavior, live Discord
delivery with owner credentials, optional third-party economy provider
behavior, and larger production fleet capacity depend on their deployment
environments. The requested built-in economy was exercised directly.
The guarded Spigot RTP path requires pregenerated terrain as documented in
[the release checklist](RELEASE_GATES.md).

