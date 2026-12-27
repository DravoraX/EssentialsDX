# 0.2.13 storage-admission verification — October 15, 2026

Development checkpoint, not universal production certification. Earlier public
artifacts and their exact-artifact evidence remain unchanged. This record scopes
new native acceptance to Minecraft 1.21.11, not the complete requested matrix.

## Exact artifact and automated checks

`EssentialsDX-0.2.13.jar`, metadata `0.2.13-SNAPSHOT`, 15,775,381 bytes.
SHA-256: `9d44fd527bf49da321db62dfec5f91b5a656037832519dfe46badc44efc160c7`.
117 canonical commands, 201 declared permissions, 27 modules, 60 bundled YAMLs.
Private build evidence: `private/build-20261015-storage-admission`.
Private native evidence/backups: `private/acceptance-20261015-storage-admission`.

The full Java 21 suite passed **744 tests**, zero failures/errors/skips, 116 XML
suites. Actual PostgreSQL 18.6 ran, rather than skipping its opt-in ledger test.
Obfuscation verification passed, 261 implementation classes renamed. An independent
consumer compiled against the frozen obfuscated JAR and Spigot API, without adding
implementation build classes/source to its classpath. No storage schema, command,
permission or public API change is introduced in this checkpoint.

## Reliability change: bounded storage-administration workers

`/edx storage` previously admitted a new async worker on every allowed invocation,
including when another invocation was waiting for SQL or owner-thread permission
checks. It now admits one action per operator and at most 16 on this server, with
immediate busy rejection and no admission waiting queue. Inspection, backup,
preview and confirmation share the gate. It does not limit ordinary sales/payments
or implement a distributed quota. Console shares one non-player identity.

Worker completion/failure, scheduling rejection and a scheduling throw all release
the admission. Identity-bound idempotent leases ensure repeated/late cleanup cannot
release a successor's permit. Recovery-review capacity checking and insertion now
share a critical section, preventing concurrent previews from overshooting 1024.
`/edx debug` adds `Storage admin actions: N/16`; bundled `storage.yml` and the
[recovery guide](STORAGE_RECOVERY.md) explain the budget and retry behavior.

Eight added tests cover unique-actor concurrency/global capacity, same-actor
duplicates, late close, invalid identity, 20 duplicate command submissions, worker
rejection, throwing scheduler and SQL failure cleanup. All 16 focused admission/
cancellation tests passed. The first focused attempt had a Mockito fixture
restubbing error, corrected with `doReturn`; its failed XML is retained privately,
not counted as passing evidence.

## Native Folia + real non-OP LuckPerms — passed

Folia 1.21.11 build 14, Java 21.0.12.1, VaultUnlocked 2.20.1 and real LuckPerms 5.5.87;
built-in SQLite economy, not an external balance provider. Separate private fixture
addon and protocol clients run only on the fixed disposable loopback server. No
production fault hook or companion addon is included in EssentialsDX.

The helper captures/restores four direct permission nodes for the existing
non-OP `DXNoPerm` actor; it never grants OP. Real LuckPerms API changes and owner-
thread assertions are used, not a mocked permission provider. A synthetic PREPARED
row contains no items and performs no inventory debit or money mutation.
Sale reference: `6b47f3b3-6db4-4c33-bab1-a8de434e3073`.

1. Base/storage permission without cancellation permission refuses cancellation.
2. Granting cancellation allows the exact reviewed preview.
3. Hold a SQLite writer while confirmation is inside SQL: diagnostics prove one
   admitted worker and one queued SQL operation. Six further storage requests
   receive immediate busy replies, without starting more storage workers.
4. Revoke cancellation permission through real LuckPerms while the read is blocked.
   Release the writer well within the 5-second SQL busy timeout. The command's
   owner-thread recheck refuses mutation; the sale remains PREPARED with no audit.
   Admission and SQL queues return to zero.
5. Restore the grant: the old confirmation is refused. A fresh exact preview and
   confirmation cancel the unstarted row, retaining one durable actor audit.
6. Restore the original controlled permission nodes while the actor is online;
   after clean server stop, verify unchanged saved inventories and money records.

The successful SQL lock lasted under one second; diagnostics reported a 663.92 ms
SQL maximum across the two attempts, no SQL failure, and admission 0/16 afterward.
The sale ends CANCELLED with exactly one `CANCELLED_UNSTARTED` audit for DXNoPerm's
UUID `76045f59-19b2-36f7-a1b6-35624eb84525`. Balance remains 1000.00, money transaction
count remains 854, and both persisted owner/actor inventories have their original
empty-inventory hash. The private addon and its remapped cache, plus the temporary
LuckPerms JAR, are moved recoverably out of the server before core regressions.

### Interrupted first native attempt — retained, not hidden

The first run passed denial, blocked-I/O revocation, six busy rejections, admission
release and stale-review refusal, but vanilla command-spam protection kicked the
non-OP actor before final cancellation. Cleanup could not restore permissions while
the actor was offline. The running helper retained its original-node snapshot;
the synthetic row was confirmed still PREPARED with no audit or money change.

The harness now waits four seconds **outside the SQL lock** before the final review,
and reconnects an offline actor for cleanup. No server protection was disabled and
the lock test was not stretched to a timeout. Retrying that same unchanged row
completed all assertions and restored nodes; both raw run logs are preserved.
The failed run is not counted as a passing full test.

## Four-platform regressions and cleanup — passed

The same frozen JAR passed built-in sale completion/rapid duplicate protection,
exact 123.45 payments in both directions, six native workstation screens and home
save/teleport/delete on Paper build 132, Folia build 14, Spigot and Purpur build 2568,
all Minecraft 1.21.11/Java 21. Paper used Vault 1.7.3-b131, Folia VaultUnlocked 2.20.1;
Spigot/Purpur used the built-in economy without a Vault bridge. These are scoped
core checks, not every command/GUI success path or recipe.

All four Java server processes exited 0 after clean native saves; the PostgreSQL
cluster was also stopped. All five disposable loopback listeners are closed.
Read-only verification passed **24/24 SQLite integrity/foreign-key checks**, with
no pending sale, temporary failure trigger or installed/remapped fixture addon.
Seller/recipient balances are 1000 on each platform and persisted seller inventories
are empty. All historical completed sales match their exact durable deposit:
24 Paper, 27 Folia, 3 Spigot, 9 Purpur. Those totals include retained older fixture
history, not the number of this checkpoint's new tests.

Warnings remain visible and documented: loopback-only offline test authentication,
legacy YAML economy migration on Paper, legacy-material support on Folia, and
example moderation salts on Spigot/Purpur. Owners must use private production
salts and proper online/proxy authentication. No new plugin exception was found in
the final four core server logs. Earlier interrupted permission-test evidence is
kept separately, not erased or described as a clean first attempt.

## Packaging and reproducibility

All 345 enumerated build inputs (source/test/resources, Gradle wrapper/build files,
obfuscator configuration and notices) match the build mirror. The public JAR's
hash/size/version/Folia metadata match the frozen tested candidate. All 60 YAMLs
retain their EssentialsDX banners; both box-style and existing RTP ASCII headers
are accepted. The initial packaging checker assumed only box-style headers and
was corrected; the JAR/configuration itself did not change.

Required bundled/adjacent notices are present. No source, mapping, private evidence,
fixture addon or database/dump/JFR is in the plugin JAR. All 83 local references in
the eight updated primary/release guides resolve. A dated private source/build/
documentation/tool snapshot is retained separately. The public 0.2.12 JAR remains
unchanged. Failed attempts are archived separately from final passing results.

## Acceptance boundaries

This proves the named owner-thread permission recheck and bounded command-worker
behavior, not atomic authorization against every permission change after that
check, every moderation/utility path, or network-wide load capacity. No new native
process-crash checkpoint is claimed here; earlier 0.2.12 boundary tests remain
[separately scoped](DEVELOPMENT_VERIFICATION_2026-10-15_BOUNDARIES.md).

Full 1.21.11–26.2 platform/feature/GUI matrix, remaining crash/independent-restore/
power-loss cases, representative Spigot I/O/fresh generation, broader provider/
staff races, live Discord/integrations, actual Pterodactyl relaunch, rendered
visuals/listened audio and long-duration memory/capacity acceptance remain open.
See [release gates](RELEASE_GATES.md). No universal readiness or zero-leak/
zero-security-defect guarantee is made; obfuscation is not decompilation prevention.
