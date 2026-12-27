# 0.2.15 command coverage and lookup fixes — October 16, 2026

Development checkpoint. The four-platform native delta run passed. This record
separates shared dispatcher gates from implementation, GUI, platform/version and
rendered-client acceptance; it is not full-plugin production certification.

## Frozen artifact and automated results

EssentialsDX-0.2.15.jar, metadata 0.2.15-SNAPSHOT, 15,777,432 bytes.
SHA-256: fa1efe6efdba3215badae3c2eb23885e2d69bcb5072c2aacc4eadb215c645683.
Private build: private/build-20261016-command-coverage.
Private native evidence/backups: private/acceptance-20261016-command-coverage.

The full Java 21 build passed **1,250 tests across 120 XML suites**, with zero
failures/errors/skips, including actual PostgreSQL 18.6 independent-pool
concurrency/admission/replay. A final full rerun with the reviewed binding contract
also passed all 1,250 tests in 6m 34s; its XMLs are archived separately from the
initial full run and focused 508-test run. No production bytecode changed between
the frozen native run and this test-only follow-up.
350 canonical source/resource/build/wrapper/notice inputs match the build mirror,
including the follow-up test-only reviewed binding contract. The first frozen
build had 349 inputs; adding that contract does not change the production JAR.
Obfuscation verification passed with 261 renamed implementation classes.
An independent consumer compiled against only the frozen obfuscated JAR and
Spigot API; no implementation source or test classes were added to its classpath.
The old 0.2.14 public JAR remains unchanged.

## Concrete fixes

- /realname no longer reads other players' mutable live display names from the
  caller's Folia region. It uses committed immutable EssentialsDX nickname
  profiles, or the online account name when no nickname is saved. It adds no
  per-player region tasks, database calls, repeating task or growing lookup cache.
- Full visible nicknames containing spaces now resolve. Color codes in saved
  nicknames are stripped for matching; the search is case-insensitive.
- Canonical vanish state hides a player even before native visibility callbacks
  finish. The viewer's native canSee rules also apply, including other plugins'
  hide rules. Self lookup and an authorized staff/console bypass are covered.
- Compatibility clarification: display names assigned only by another plugin
  are not an EssentialsDX nickname registry. This is explained in the nickname
  configuration. No storage schema, permission or migration changes are needed.
- /inspect samples actual modified maximum health on the target owner instead
  of always printing /20. The native MAX_HEALTH query remains the production
  implementation; the thin lookup boundary is injectable for headless unit tests.
  Existing private-reply authorization and actor/target ownership remain intact.

Ten new nickname cases cover multiword/color/cache behavior, hidden/native-hide
rules, self and console behavior, missing/reset nickname, duplicate hidden aliases
and no-argument handling. Two inspect cases check modified/default maxima and
owner-thread sampling.

## Actual command installation and GUI inventory

[CommandInstallationCoverageTest](../src/test/java/com/dravorax/essentialsdx/command/CommandInstallationCoverageTest.java)
invokes the same production installers with real CommandRegistry/ModuleManager and
bundled module settings. The seven supplemental registrations are now colocated
with the main installer, without changing their permissions, modules or handlers.
All **117 canonical commands and 17 aliases** resolve to the expected actual
binding/permission against a separately reviewed 117-row contract, rather than
accepting whatever handler happens to be installed. **466 dynamic tests** cover authorized routing, missing
permission, module-off and command-off, with alias/namespaced forms and denied
tab completion. The one non-modular root command deliberately has no module-off row.

Feature handlers are test doubles in that routing matrix. It does **not** certify
a successful punishment/sale/teleport, every argument combination or every GUI
action. The [versioned coverage inventory](COMMAND_COVERAGE_0_2_15.md) records all
117 rows, verified implementation-suite references, earlier scoped native evidence
and required actions for 14 GUI families. Earlier passing work is preserved.
Full L1 feature/GUI acceptance remains open; the inventory makes those gaps explicit.

## Native exact-artifact delta checks

Sequential Folia, Paper, Spigot and Purpur 1.21.11 runs all passed. Each used the
same frozen candidate, existing OP controller/target and non-OP actor, private loopback
bind and retained stopped-data/native-player/old-JAR backups. The separate helper
grants only /realname temporarily on the actor owner; it never grants OP or edits
persistent LuckPerms roles. The target must start with no saved nickname.

Passed assertions: denied before/after the temporary grant; colored multiword
nickname resolves; vanished target is not disclosed to the non-OP viewer; staff
bypass and unvanish work; /inspect reports a native max-health value of 40; nickname,
maximum-health base and permission grant were restored. Each platform then checked
134 namespaced canonical/alias labels with an unprivileged living player and no
unauthorized menu opens, followed by economy/payments, home and six-workstation
regressions, diagnostics and clean shutdown. All four owned Java processes exited
with code zero; the private helper and its remapped copy were removed recoverably.

| Exact server fixture | Native lookup/health | Namespaced denials | Economy/home/six workstations | Clean exit |
|---|---|---:|---|---|
| Folia 1.21.11 build 14, Java 21 | PASS | 134 | PASS | 0 |
| Paper 1.21.11 build 132, Java 21 | PASS | 134 | PASS | 0 |
| Spigot 1.21.11, 4598-Spigot-56165ca-d74c5d8, Java 21 | PASS | 134 | PASS | 0 |
| Purpur 1.21.11 build 2568, Java 21 | PASS | 134 | PASS | 0 |

That is **536 native unprivileged canonical/alias denials**, not 536 successful
feature workflows. Independent post-stop checks verified all four exact installed
JAR hashes, absent helpers, non-OP actor, restored null nickname/base maximum
health of 20, preserved actor inventory, empty seller inventory, both expected
balances of 1,000 and no pending sales. The retained completed-sale totals are
29/26/5/11 for Folia/Paper/Spigot/Purpur; every completed row still has exactly its
recorded successful credit. Existing ledger history was not rolled back.
Natural health regeneration and routine player timestamps are not claimed to be
byte-identical to the stopped backups.

The final stopped-fixture check passed **24/24 SQLite integrity and foreign-key
checks**, with no temporary failure trigger. All four Minecraft listeners and the
local PostgreSQL listener were verified stopped. The public packaged JAR matches
the frozen hash/size; all 60 YAML banners and three notices are present, with no
duplicate ZIP entries or private helper/source/mapping/database/JFR content.
The preceding 0.2.14 public artifact retains its original checksum unchanged.

These native denials cover namespaced forms; bare forms are exercised by the unit
dispatcher matrix, not silently claimed as another native run. Normal server
spam/rate protections remain enabled; command pacing is deliberately conservative.

No exception/ERROR/SEVERE appeared in the archived final server logs. Warnings
were retained, not suppressed: loopback offline-mode fixtures, upstream legacy/
update/profiler notices, Paper's existing YAML-to-SQLite migration notice and the
disposable Spigot/Purpur moderation salt warning. A production owner must set a
private `modules/moderation/config.yml` `ip-hash-salt` of at least 16 characters;
fixture defaults are not deployment approval. These short sequential runs do not
measure large-network capacity or long-duration memory retention.

## Failed headless run retained

The first focused run passed all 466 registration gates, but a new native
attribute read attempted to initialize Bukkit's registry in the headless mock.
The resulting class-initialization/stubbing failure contaminated later static-mock
fixtures (29 failed cases). Those XMLs are retained separately. The corrected
fixture injects only the native maximum-health lookup boundary and asserts target
ownership; production still uses the real native attribute API. The subsequent
508-test focused run and full 1,250-test run both passed. No assertion was skipped,
no fake global registry was installed and no runtime permission was weakened.

## Still outside this checkpoint

Full handler/GUI workflow acceptance, the requested 1.21.11–26.2 platform matrix,
sustained load/capacity, actual Pterodactyl relaunch policy and rendered visuals/
audio remain unverified beyond their existing recorded scopes. Spigot fresh-
generation RTP still requires pregenerated destinations/margins.
The completed named L2 recovery matrix remains closed within
[its recorded scope](DEVELOPMENT_VERIFICATION_2026-10-15_RECOVERY_MATRIX.md);
unrelated lookup fixes do not relabel old crash evidence as a new crash run.
