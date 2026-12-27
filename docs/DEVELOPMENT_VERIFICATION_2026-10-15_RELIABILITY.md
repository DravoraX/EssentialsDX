# 0.2.11 reliability verification — October 15, 2026

Development checkpoint, not universal production certification. Previous public
JARs and their native evidence remain unchanged.

## Exact artifact

- Filename `EssentialsDX-0.2.11.jar`; metadata `0.2.11-SNAPSHOT`.
- 15,771,454 bytes; SHA-256
  `2d0c0a6a6642c1c4ab3667379bd60ada6fabae9a50d2905ba011aeec3efdfca0`.
- 723 automated tests passed; zero failures/errors/skips, including the actual
  PostgreSQL integration test. 113 XML suites retained privately.
- Obfuscation verification passed: 259 implementation classes renamed; resources
  and notices preserved. Test/fault addons are separate and never distributed.
- 117 canonical commands, 200 declared permissions, 27 modules, 60 bundled YAML files.

Build/source/mapping evidence: `private/build-20261015-recovery`.
Native and failed-attempt evidence: `private/acceptance-20261015-recovery`.
The earlier same-version **test candidate** with SHA `5574e447…` is archived as
`EssentialsDX-0.2.11-before-spigot-load-fix.jar`. Its failing test found the bug below;
it was never publicly packaged and is not relabeled as the final artifact.

## Fixed: cold generated Spigot chunks were never loaded

The new native test passed warm Overworld travel but rejected a fully generated,
cold Nether destination. Inspection of the exact local CraftBukkit implementation
showed that `getChunkAt(x,z,false)` creates a **lazy handle**, not a disk load.
The old adapter returned true for that handle, then correctly rejected the still
unloaded chunk before acquiring a retention ticket. The earlier warm-Overworld
check did not exercise this failure.

The Spigot fallback now performs a real `loadChunk(...,false)` in its bounded
one-load-per-tick queue, acquires its reference-counted owner ticket and releases
the generic cold-load request before returning. Already-loaded chunks retain any
pre-existing generic requests. Missing/partial chunks are refused; no worker-thread
Bukkit generation or Folia synchronous fallback was introduced. New tests verify
load/ticket/release ordering, no generation, missing/partial refusal and cleanup.
The pregeneration hint now requires an actual preflight rejection, not just
failure to obtain a usable chunk.

The final JAR passed Spigot Overworld/Nether/End travel twice. Each destination
showed titles 5,4,3,2,1, arrived inside the test annulus and stayed connected for
ten seconds. These were explicit **0–16-block annuli** inside existing 9×9 native
`Status=minecraft:full` neighborhoods, independently decoded on disk. A populated
region-header entry alone is not proof of FULL generation.

The first repeat ran alongside two deliberate process force-stops and recorded
roughly 5.4–5.7-second Spigot tick delays. It arrived without client timeout. The
quieter second repeat completed each search/travel in roughly 5–7 seconds,
including its five-second warm-up. This is not a stall-free disk-I/O guarantee.
Fresh generation remains guarded; Spigot has no Paper-style asynchronous native
generation path. Broad-world/representative I/O acceptance remains open.

## Fixed: cross-server sale reservation race

Checking for a pending sale and inserting the new reservation were separate SQL
transactions. Two server instances could both pass. Live sales now use one
owner-lock/check/insert transaction: a durable owner row and PostgreSQL row lock,
or SQLite's immediate writer lock. Reservation creates no balance; old unresolved
backlogs are preserved.

Tests cover 32 concurrent attempts from independent pools admitting only one,
independent owners, cancellation/completion, legacy backlogs, failure rollback,
and abrupt child-JVM exit before/after admission commit. Native Paper/Folia
sale/payment regressions also passed on the final JAR.
All shared-database nodes must upgrade together to honor the new guard; older
nodes/direct SQL writers do not acquire it. Minecraft inventories remain separate.

## Full-inventory native sale process interruption — passed

Authorized loopback-only fixtures: Paper 1.21.11 build 132 with Vault 1.7.3-b131,
Folia 1.21.11 build 14 with VaultUnlocked 2.20.1, Java 21.0.12.1, Windows 11.
Economy was EssentialsDX built-in SQLite, not an external provider.

Both used 36 inventory slots: four named/lore diamonds, four ordinary diamonds
and 2,176 unpriced barriers. A baseline logout persisted the full inventory. A
separate **private test addon** held SQLite's writer while the real sale saved
its native receipt and 35 retained custom/unpriced stacks, with `DEBIT_INTENT`
and balance 1000 still durable. A watcher checked fresh proof, candidate hash and
the exact loopback listener's Java PID before terminating only that test process.

- Paper: proof `1792045964525`; force-stop `1792045965904`.
- Folia: proof `1792045965058`; force-stop `1792045966091`.
- Same JAR restarted; joining reconciled one 400 credit, without another removal.
- Exact retained native item metadata matched its canonical hash on reconnect.
- A second login did not replay debit/credit or return sold diamonds.
- Test inventory was cleared and seller balance restored to 1000.

This proves one important native boundary with full/custom inventories, not every
crash instant, hardware power loss or independently restored inventory/SQL backups.
`ECONNRESET` during deliberate termination is expected test evidence.

## Actual PostgreSQL concurrency and tested restore — passed

A PostgreSQL 18.6 cluster was created under a new disposable directory, bound only
to `127.0.0.1:55439`, without a Windows service. Its local test trust authentication
is not a production security configuration. Binaries came from the
[official Windows download route](https://www.postgresql.org/download/windows/)
to [EDB binary archives](https://www.enterprisedb.com/download-postgresql-binaries).
Version 18.6 was identified by the server executable, not inferred as universally supported.

The real test used two independent pools, 200 competing transfers, exact-decimal
replay, 20 concurrent sale completions and 32 concurrent sale admissions. It passed
in the final suite, not skipped. Each retained isolated schema contained 202 money
transactions and balances `12.12345678`, `100`, `12.34`.

A `pg_dump` custom-format backup restored into a **different database**. Accounts,
transaction identities/payloads and sale rows compared exactly in both retained
schemas. The cluster stopped cleanly. The dump remains private; no real server or
external account changed. This is ledger integration/restore, not native PostgreSQL
deployment acceptance under every network interruption.

## Other exact-artifact checks

Paper/Folia passed exact 123.45 payments both directions, rapid hand-sale duplicate
protection, six workstation screens and home create/travel/delete. Both also
passed reviewed admin module disable/enable and Overworld/Nether/End RTP, with
five title ticks before movement and connected clients ten seconds afterward.
Spigot and Purpur also passed the payment/rapid-hand-sale, six workstation and
home create/travel/delete checks. Purpur passed module disable/enable and all
three RTP destinations. Its OP bypass was enabled: that run does **not** verify
five-second titles. The explicit five-title checks above were Paper/Folia/Spigot.
Protocol checks are not rendered-client or listened-audio acceptance.

## Ten-minute Folia workload and full-window JFR

Four existing OP fixture identities, each at least 512 blocks apart, cycled
balance, one-unit circular payments and next-region healing every two seconds.
The 601.060-second measured interval completed 298 rounds and **1,192 commands**:
400 balance reads, 396 payments and 396 heals. The independent analyzer matched
400 balance replies, 396 payer replies, 396 recipient notices and 396 heal replies,
with no early disconnect, unexpected reply or client error. Both region scheduler
workers #0/#1 executed commands. No LuckPerms provider was installed in this run;
the real-provider 0.2.10 evidence remains separately scoped.

The 650-second JFR covers the entire interval, 06:45:38–06:56:28 UTC. Shared
Windows 11 laptop: Intel i7-1165G7, four physical/eight logical cores, 16 GB RAM;
not dedicated server hardware. Other local acceptance work overlapped the run.
Whole-JVM after-GC samples: 516.34–566.34 MiB, first 561.34, last 516.34; 16 GC
events, 153.31 ms summed pauses, maximum per-collection pause sum 32.11 ms.
Mean normalized whole-JVM CPU was 2.57%; JFR reported no data-loss events.
Neither heap nor CPU is plugin-only or a large-network/no-leak benchmark.
Two recorded JVM method-handle resolution `NoSuchMethodError` events were not
uncaught errors in the server log. The recording's zero-valued vanilla tick-time
events are not a Folia regional tick-latency measurement and are not used as one.

Final Folia diagnostics: five scheduled tasks, zero active asynchronous work,
active teleports, retained teleport chunks, pending TPA and queued writes.
825 session SQL transactions averaged 2.87 ms, maximum 62.08 ms, zero failed;
34 profile saves averaged 34.44 ms, maximum 91.87 ms, zero failed. Two configuration
saves included a 110.24 ms maximum. These are session counters, not command latency
percentiles or only the timed interval. Teleport timing includes the five-second
warm-up, rather than misreporting it as SQL/server processing time.

Evidence: `soak-25580-1792046632525.jsonl`, independently checked by
`tools/acceptance/analyze-soak.cjs`, and `folia-0.2.11-ten-minute.jfr` privately.

## Shutdown, integrity and package checks

All four server processes stopped cleanly with exit 0 and saved native worlds/player
data. Temporary Spigot profiles/countdown settings match their original backups;
world-border centers were restored by the helper. Paper/Folia countdown files were
unchanged. Test addons were moved out of `plugins` into private archives recoverably.
All four loopback listeners and disposable PostgreSQL listener are closed.

Read-only checks passed **24/24 SQLite integrity and foreign-key checks** across
economy, moderation, kits, maintenance, speeds and grouped-file recovery databases.
All four economy ledgers have zero pending sales. Historical completed sales each
match their exact deposit transaction (Paper 19, Folia 22, Spigot 1, Purpur 7).
Seller/recipient persisted balances are 1000 on each fixture; native seller
inventories are empty after cleanup. Those totals include older retained fixture
history and are not counts of this checkpoint's new tests. Spigot/Purpur's preserved
example moderation hash salts still need owner-supplied private values before
production; working diagnostics do not make that warning disappear.

The final obfuscated artifact also passed independent API-consumer compilation
without source/build classes on its classpath. All 338 production/test/resource/
build inputs matched the build mirror; 450 archived source/build/docs/tool files
matched their canonical originals. Public JAR hash/size/version/Folia metadata
and license checks passed. All 60 YAML resources retain an EssentialsDX comment
banner. Sources, mappings, private evidence, databases/dumps/JFR and fault addon
classes are absent from the JAR. The previous public 0.2.10 hash is unchanged.
Obfuscation is a deterrent, not a decompilation lock or proof of no security defects.

The user asked to keep restart testing local and asked for a real-client attempt.
The installed computer-use skill requires a desktop runtime that this session does
not expose. No GUI automation, rendered-client inspection or listened-audio check
was performed; protocol evidence is not substituted. Actual Pterodactyl relaunch
likewise remains unverified, not falsely closed by local shutdown tests.

## Still open

Full requested 1.21.11–26.2 server/feature matrix; every command/GUI success and
failure path; every intermediate native crash/restore boundary; representative
Spigot disk/generation workloads; broader permission-provider/post-authorization
races; live Discord/other integrations; Pterodactyl relaunch; rendered visuals,
listened audio, long-duration memory and representative network capacity.
External economy-provider recovery is optional for the user's built-in-only setup,
but is not verified here. Deliberate Folia restrictions remain.

See [release gates](RELEASE_GATES.md). No blanket claim of all features perfected,
no possible backdoors/security defects, zero leaks, arbitrary-command exactly-once
execution or universal production readiness is made.
