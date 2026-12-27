# 0.2.9 reliability verification — October 9, 2026

This is a development checkpoint, not universal production certification.

## Exact artifact

- Public filename: `EssentialsDX-0.2.9.jar`; metadata: `0.2.9-SNAPSHOT`.
- Size: 15,770,481 bytes.
- SHA-256: `2d4a2f80bb14cf94662e88af92bd9f6fda269792753485e8f2bb101b175c27e2`.
- Java 21, offline Gradle build; 714 passed, zero failed, one optional PostgreSQL
  integration skip. XML, source checkpoint and private mapping are preserved under
  `private/build-20261009-reliability`, never packaged in the public JAR.
- 259 implementation classes renamed; resources/notices retained; no source,
  mapping or native-fault addon packaged. Independent API consumer compiled against
  this obfuscated JAR and Spigot API only, including the new asynchronous setters.
- 117 canonical command labels, 200 declared permission nodes, 27 modules,
  60 bundled YAML resources.

## Implemented and automatically checked

Maintenance/IP modules use committed/audited local SQLite state, UUID access,
server-local address HMACs, expiry, role/duration checks and bounded workers.
Startup refuses missing primaries with recovery sidecars; closing is idempotent.
Trusted kit command rewards use owner allowlists, receive permission, grant-linked
ordered reservations and uncertain-outcome REVIEW rather than blind replay.

Sales now persist an owner-specific receipt in the same native player save as the
removed inventory. Reconnect can complete a proved pending intent without repeating
removal/credit. New sales cannot overwrite an unresolved earlier receipt. The sell
GUI selects previews while native items stay with the player; shortcuts/close never
own, refund or drop those items. Stale selections/permissions/prices are rechecked.
The UX review informed the selection/confirmation/cancel wording and interaction.

Built-in profile mutations stage/save before publishing. Tests cover ordering,
failure, bounded admission, shutdown drain, concurrent arrival during writes and
nickname confirmation/visual ordering. Deferred nickname admission rechecks
permission/configuration on the appropriate owner. Legacy primitive locations and
imports now commit before publication, with worker-only blocking APIs. Async public
home/warp setters are the supported replacement for synchronous Player setters.

Spigot RTP defaults to a sliced pre-generated-neighborhood check and loading with
`generate=false`. Automated tests verify rejection before chunk/block work and the
generated path. This refuses unsafe fresh generation rather than supplying a missing
async API. Read the [operator/compatibility guide](RELIABILITY_0_2_9.md).

## Native Paper and Folia 1.21.11 checks

Windows 11; Java 21.0.12.1; loopback-only, explicitly authorized disposable servers
and offline test accounts. Existing OP/non-OP permissions were not newly granted.
Paper build 132 with classic Vault 1.7.3-b131; Folia build 14 with VaultUnlocked
2.20.1 (plugin metadata reports Vault). Economy was EssentialsDX's built-in SQL,
not an external balance provider. Folia used two target region workers.

Both platforms passed on the exact artifact:

- Non-OP command denials; maintenance UUID admission, blocked login and durable OFF.
- IP login block, private digest and audited revocation, followed by allowed login.
- Sell selection/cancel keeps items; confirmed four-diamond sale pays exactly 400;
  rapid hand sales do not pay twice. Exact 123.45 transfers conserve both balances.
- Owner-allowlisted console/player kit commands finish their reserved rows in order;
  reconnect does not repeat them. Fixture inventories/balances were restored.
- Nickname file visibility before success, reconnect retention and durable reset.
- Home command/create/rename/delete, reviewed cancel and rapid confirmations.
- Admin COUNTDOWN module disable/enable with reviewed configuration commit.
- Overworld/Nether/End RTP, connected clients ten seconds after arrival; five title
  packets (5,4,3,2,1) before movement. Warm-up timing was independently rechecked.

### Interrupted native sale checkpoint

A **separate disposable fault addon** temporarily held the SQLite writer lock during
sell-menu close. The harness read actual native NBT and SQL: matching receipt,
empty inventory, balance 1000 and `DEBIT_INTENT` for a 400 sale, before any credit.
Only the verified loopback fixture Java PID was force-stopped, then the same artifact
restarted. Both platforms recovered to balance 1400 and one transaction, retained
empty inventory, and did not replay on a second login. Balances were restored to 1000.

Paper's forced stop followed the intentional SQL lock timeout while the intent was
still pending; Folia was force-stopped about 1.2 seconds after native proof, before
the lock timeout. This checks that particular boundary, **not every crash instant**.
Initial acceptance-tool decoding/confirmation and watcher-parser errors were fixed;
their earlier logs/candidate evidence are retained, not substituted for final checks.
Fault addon sources/JAR remain private test tooling and must never be installed live.

After the final clean shutdowns, read-only checks of all six local SQLite databases
on each Paper/Folia fixture returned `integrity_check=ok`. Both sale references were
COMPLETE with exactly one DEPOSIT transaction, their matching native receipts and
empty native inventories. Restored balances were 1000; maintenance was OFF. These
post-run checks do not simulate physical corruption or certify backups/restores.

Paper/Folia final restarts and ordinary shutdowns were clean. Folia's post-restart
doctor/debug showed ready durable storage, maintenance OFF, zero active teleports/
retained chunks/queued writes, and heap explicitly labeled whole-server JVM memory.
Small fixture numbers and a quiet snapshot are not memory-leak/load certification.

## Spigot 1.21.11 checks

Spigot 4598 (`56165ca-d74c5d8`, unobfuscated; banner reports CraftBukkit), Java 21,
local port 25583. The exact artifact loaded and shut down cleanly. For ordinary
large-radius ungenerated candidate neighborhoods, all three destinations refused
in 98/287/128 ms, kept the client connected and named the pregeneration setting.
No new persisted chunk locations appeared during those requests (10,543 baseline).

An initial assumption that the spawn neighborhood was generated was incorrect;
the guard correctly rejected that candidate. The fixture then explicitly generated
225 chunks while no test client was online, reduced the Overworld test radius to
20–64, and reloaded through the reviewed confirmation. Guarded Overworld travel
succeeded and the client stayed connected for ten seconds after arrival. Debug
settled at zero active teleports/retained chunks. The precise added force-load range
was removed, and the fixture's original world-profile configuration restored.

Native **pregeneration setup itself** produced a roughly 2.9-second keep-up warning.
This is evidence for requiring prior pregeneration, not a fresh-generation performance
success or a representative large-world I/O benchmark. Generated Nether/End acceptance
and broader Spigot commands remain open. A legacy example moderation hash-salt warning
remained in this private fixture; owners must configure a private salt before deployment.
Spigot's Windows console charset rendered some Unicode as question marks; client
packet text remained readable. Rendered-client acceptance is still required.

## Purpur 1.21.11 startup checks

Purpur 1.21.11 build 2568 (`f57bd86`), Java 21, local port 25584: the exact artifact
passed startup, `/edx doctor`, performance diagnostics, maintenance status and clean
shutdown. Diagnostics reported zero active teleports/retained chunks/queued writes;
heap was labeled whole-server JVM memory. The fixture retained the same legacy
moderation hash-salt warning described above. This was a startup/diagnostic check,
**not a complete Purpur feature test**. All four disposable servers are stopped;
the fault-injection addon was removed recoverably from Paper/Folia plugin folders.

## Remaining acceptance

The complete requested 1.21.11–26.2 matrix, every command/failure path, real contextual
LuckPerms changes, external providers/integrations/real Discord/PostgreSQL, unusual
full inventories at every crash point, manual-restore/power-loss recovery, host-supervised
Pterodactyl relaunch, rendered Minecraft/audio acceptance, sustained memory/load and
representative massive-network capacity remain open. YAML snapshots still scale with
stored data size; bounded admission is not a throughput guarantee. IP policies/audits
are local, separate from the moderation case/history GUI. Arbitrary command effects
cannot be exactly-once or made Folia-safe by this plugin. See [all gates](RELEASE_GATES.md).

The public package is `dist/development-20261009-reliability`: the verified JAR,
installation README and license/notices only. Production source hashes match the
private source checkpoint; all four final fixture JAR hashes match the public JAR.
No disposable fixture Java processes/listeners were left running.

Obfuscation raises reverse-engineering effort; it cannot prevent Java decompilation,
prove absence of backdoors, or enforce an AI PIN/recovery-code security boundary.
