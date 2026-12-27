# 0.2.14 deferred staff-action verification — October 15, 2026

Development checkpoint. Earlier exact-artifact results stay attached to their
original JARs; this record does not certify the full requested version matrix.
The unchanged JAR has a later [recovery-matrix follow-up](DEVELOPMENT_VERIFICATION_2026-10-15_RECOVERY_MATRIX.md):
36 native scenarios and 772 full automated tests passed. The original 763-test
build results below remain attached to their original run, not overwritten.

## Exact artifact and full build

`EssentialsDX-0.2.14.jar`, metadata `0.2.14-SNAPSHOT`, 15,776,735 bytes.
SHA-256: `fc8eda6591127c45a43d131b3917ba64a970360c0fc87b406fa23ff3e86cf2cc`.
117 canonical commands, 201 declared permissions, 27 modules, 60 bundled YAMLs.
Private build evidence: `private/build-20261015-staff-actions`.
Native evidence/backups: `private/acceptance-20261015-staff-actions`.

The full Java 21 build passed **763 tests**, zero failures/errors/skips, 117 XML
suites, including actual PostgreSQL 18.6. The focused 28-test command/helper suite
also passed. Obfuscation verification passed with 261 implementation classes
renamed; an independent consumer compiled against the frozen final JAR plus
Spigot API without adding implementation source/build classes to its classpath.
No permission, command, public API or storage-schema migration is introduced.

## Fixed actual deferred-action gaps

`/glow`, `/sudo` and `/inspect` previously queued target work without the newer
actor-owner authorization handoff, then replied from the target callback. These
paths now share bounded owner-thread authorization and a target-owned callback.
The helper's existing utility behavior remains covered by its regression tests.

- Glow rechecks base/others permission on the actor owner and configuration
  revision/module/command switches before target work. Replies return to the
  actor. An explicitly named self target no longer incorrectly needs `.others`.
  Extra arguments are refused rather than ignored.
- Sudo retains its existing base permission and mandatory/configured command-root
  blocks. Deferred authorization, configuration revision checks and actor-owned
  replies are added. A false downstream result no longer claims success; the
  warning explicitly says a downstream command might have partially executed,
  rather than promising that no side effect occurred or retrying automatically.
- Inspect reads target-owned fields only on the target owner, captures immutable
  reply values, and returns to the actor owner. Permission/configuration are
  checked again before sending the private snapshot, so revocation during reply
  queuing withholds that data.
- Reload, disabled commands or stale remote authorization refuse queued actions.
  Remote authorization has the existing one-second freshness bound. This is not
  an atomic transaction with a third-party permission provider's later changes.

Two new configurable messages retain small-caps/semantic color styling. Existing
cross-entity Folia restrictions remain; sudo cannot make an arbitrary downstream
plugin command region-safe. No extra sudo/inspect `.others` permission is invented.

Nineteen new tests assert owner-correct reads/mutations/replies, permission changes,
reload/disabled-command refusal, target retirement, glow self/others distinctions,
private reply revocation and downstream false-result feedback.

## Checklist cleanup, not deleted requirements

The previous release checklist mixed completed fixes, broad test coverage,
environment-only checks and optional integrations. Its full contents are preserved
in [acceptance history](ACCEPTANCE_HISTORY_2026-10-15.md). The current
[release checklist](RELEASE_GATES.md) separates four local workstreams from actual
host/client checks and optional providers. Built-in-only deployment is not blocked
by an unspecified external balance provider. The original requirements audit is
still linked; no passing test silently removes requested version/feature coverage.

## Native Folia/LuckPerms — passed

Folia 1.21.11 build 14, Java 21.0.12.1, real LuckPerms 5.5.87 and
VaultUnlocked 2.20.1, built-in SQLite economy. The existing non-OP actor and target
were over 2,048 blocks apart, across separately owned Folia regions. No OP grant
was added. The private helper changes/restores only its controlled permission
nodes and fixture player state; it asserts native entity ownership.

The final `real-permissions-1792068316245.jsonl` run passed all 16 queued
revocations: heal, feed, fly, god, speed, ping, gmc, gms, gma, gmsp, walkspeed,
flyspeed, clearinventory, glow, sudo and inspect. Glow revokes its separate others
node; sudo/inspect revoke the documented base node, not invented permissions.
Observed remote health/food/inventory/mode/flight/speeds/glow and speed storage
remain unchanged after denied requests. Contextual world grants, base denial,
allowed cross-region heal/glow/sudo/inspect and revocation during speed I/O passed.
The accepted speed preference may commit, but revoked runtime application did not.

Cleanup restored the original controlled nodes, player state and empty speed
preferences, then confirmed ordinary non-OP denial again. A separate OP native
test verified actual glowing metadata toggling/restoration, the sudo target's
real ping response and the actor's complete private inspect fields. Folia's
sale/payment, six-station and home-save/travel/delete regressions also passed.
Those core runs had the inactive private fixture helper and real LuckPerms installed;
the helper is not part of the plugin artifact.

## Native attempt handling

The first real-LuckPerms attempt stopped before the permission loops: vanilla
regeneration changed target health 8→9 and food 7→8. Its finally path restored
controlled permissions, target state and empty speed preferences; the server then
stopped cleanly. Raw failure/cleanup/server logs remain archived.

The separate private fixture helper cancels regeneration/food events for only the
exact disposable target while active. A second attempt showed that peaceful-mode
food restoration bypasses that food event: health stayed 8 but food changed 7→8.
Its cleanup also restored original state; all failed attempts are retained.
The stopped fixture's properties were backed up and difficulty temporarily changed
from PEACEFUL to NORMAL, matching the fixture's intended assumptions. The third
attempt showed that the persisted world still retained Peaceful; the real server
console difficulty command set the running world to Normal before the final pass.
Explicit
heal/feed setters remain observable. No production binary, permission check or
spam protection was weakened; the original server properties must be restored
after final shutdown. Both were restored (including an exact properties checksum),
and the temporary private helper/remapped cache/LuckPerms JAR were moved recoverably
out of the fixture after its clean exit. This isolates game regeneration from
permission assertions without disguising the three invalid baseline attempts as passes.

## Four-platform regressions and cleanup — passed

The frozen final JAR passed native glowing metadata toggle/restoration, real sudo
ping execution/target reply and complete actor inspect output on **all four**
1.21.11 fixtures. Paper build 132, Spigot 4598-Spigot-56165ca-d74c5d8 and Purpur
build 2568 used ordinary existing OP accounts and no companion test addon;
Folia additionally has the real non-OP permission workflow above.

All four also passed sale/rapid duplicate protection, exact payments both ways,
six native workstation menus and home save/travel/delete. Tests ran sequentially
on a memory-constrained shared laptop with a 1 GiB fixture heap; these are
functional results, not representative latency, retained-memory or network capacity.
All final Java processes exited 0 after clean saves. PostgreSQL is also stopped;
all five disposable listeners are closed. Temporary helper/remapped cache and
the test LuckPerms JAR were removed recoverably after restoring grants/state.

All **24/24 SQLite integrity and foreign-key checks** passed, with no pending
sales or temporary failure triggers. The two economy fixture balances remain
1000 per platform and persisted seller inventories are empty. Exact completed
sale-credit checks cover retained history: 25 Paper, 28 Folia, 4 Spigot, 10 Purpur;
these are historical fixture totals, not this increment's new-test counts.
Saved final diagnostics show zero async work, admin admissions, active teleports,
retained chunks, pending TPA and queued writes. The ad hoc checker initially
expected a space after every `queued=0`; Discord's comma-separated counter caused
a false assertion. Numeric counter parsing was corrected and all four saved
snapshots passed. That preliminary checker output is retained privately.

## Packaging and reproducibility

All 346 enumerated canonical build inputs match the tested build mirror. Public
hash/size/version/Folia metadata match the frozen candidate. Required bundled/
adjacent notices and all 60 YAML banners were checked. All 103 local references
in nine updated guides resolve. No source, mapping, private
test addon, database/dump/JFR or credential is in the plugin JAR. The previous
public 0.2.13 hash is unchanged. Updated local references are checked, and dated
source/build/docs/test-tool snapshots and failed attempts remain private.

## Remaining scope

The finite local workstreams still include remaining command/GUI acceptance,
named sale/recovery failure cases, the requested version/platform matrix and
sustained workload qualification. Actual Pterodactyl relaunch and rendered/audio
review are host/client checks. No universal production-readiness, physical
power-loss, large-network capacity or zero-leak/security-defect guarantee is made.
