# EssentialsDX release checklist

Updated December 20, 2026. This page separates unfinished engineering from completed
evidence, optional integrations and checks that require a real host/client.
It is not a list of missing commands, and it must not grow a new vague gate after
each passing test. The original detailed checklist is preserved in
[acceptance history](ACCEPTANCE_HISTORY_2026-10-15.md); original requirements remain
in the [requirements audit](FULL_PROMPT_AUDIT_2026-09-15.md).

## Current usable scope

The 0.4.30 release adds the bounded multiplayer Stats admission fix, shared
Balance Top reads, and clean Regional startup refusal when MultiRegionDX cannot
enable. The [scale and compatibility audit](AUDIT_2026-12-18_SCALE.md) contains
the exact JAR identities, 1,902 source-regression cases, a 13-build Standalone
matrix, actual Regional worker pairs, and official Minecraft 26.2 screenshots
and teleport/kit acceptance. The [command inventory](COMMAND_AUDIT_0_4_30.md)
records all 123 canonical commands on each edition and their base permissions.
Use Java 21 for 1.21.11 and Java 25 for the 26.x releases.

The latest Standalone and Regional artifacts are in
`dist/release-0.4.30`, with their exact
verification record. The production worker
dependency currently refuses Paper 26.1.1 alpha and Folia 26.2 beta.
EssentialsDX Regional now fails cleanly on those unsupported combinations.
The Standalone JAR passed checks on both.

Local capacity testing includes real Folia, Paper and Purpur workers, PostgreSQL,
Redis and Velocity, 48 simultaneous Regional clients and 32 simultaneous Standalone
clients, plus 192 synthetic concurrent account actors against four real
PostgreSQL worker pools. Hardware, durations, data-integrity assertions and
memory samples are recorded in the scale audit. A large production fleet's
capacity depends on its hardware, plugins, network and actual workload.

The 0.4.28 Standalone candidate
and 0.4.28 Regional candidate
add configurable seven-category leaderboards and improved Homes, Kits,
Stats and Balance Top menus. The final artifacts have 1,897 passing automated
cases across the full and corrective runs, one Windows symbolic-link check
skipped, 33 live Regional checks on two API 1.5 workers, and 18 captured menu
screens per platform on Paper, Folia, Purpur and Spigot 1.21.11. Paper and
Folia 26.2 passed seven additional startup and console assertions each.

The matching Velocity companion
passed the Regional packet-visibility run. See the
[0.4.28 audit](AUDIT_2026-12-15.md) and the
artifact verification.


The 0.4.27 Regional preview
and Velocity companion
passed 27 focused automated tests and 17 live checks. The live fixture used two
Folia 1.21.11 workers, the supplied MultiRegionDX API 1.5 worker and Velocity
JARs, and PacketEvents 2.15.1. Tests covered both transfer directions, capture
without a current acknowledgement, silent reconnect, and reveal after proxy
acknowledgement. The packet filter withheld four tab records and three native
player spawn packets in the test. Exact evidence

The 0.4.26 Regional preview
adds worker-local vanish. Eleven targeted automated tests and 21 live checks
passed on two Folia 1.21.11 workers. The checks covered local tab and entity
visibility, live bypass permission changes, silent quit, reconnect and
managed transfer refusal. Use the 0.4.25 full release below for the wider
regression coverage. 0.4.26 preview evidence

- 0.4.25 Standalone for standalone servers.
- 0.4.25 Regional for managed MultiRegionDX workers.

The regional build uses the private API 1.2 baseline by default. API 1.5 network
TPA and RTP require explicit enablement and live acceptance with the matching
worker runtime before replacing the deployed Network pair. Follow the
[regional setup and acceptance instructions](MULTIREGION.md).

The 0.4.25 JARs passed 1,890 automated tests across the full Gradle suite,
including all 21 PostgreSQL suites. Windows skipped one symbolic-link test.
Regional passed 202 live checks across two Folia 1.21.11 workers
using API 1.2. The checks verified the cost shown at confirmation, a single XP
debit, tier and XP persistence across transfer, insufficient XP, a simulated
database failure, travel refusal during review, and origin-worker recovery.
Standalone passed its Folia smoke checks, eight Paper/Folia receipt scenarios
and the Paper/Purpur camera checks on 1.21.11.
Exact 0.4.25 verification

### 0.4.24 verification

The exact 0.4.24 JARs passed 1,887 automated tests, including all 21 PostgreSQL
suites. Windows skipped one symbolic-link check. The Regional JAR passed
196 checks across two Folia 1.21.11 workers using MultiRegionDX API 1.2.
The new coverage includes shared kit payments, cooldowns and overflow across
a managed transfer, interrupted delivery recovery, audited console quarantine,
nearby camera attachment, and mode restoration when the target disconnects.
Standalone passed its Folia smoke checks, Paper/Folia receipt checks, and
Paper/Purpur camera checks on 1.21.11.
Earlier local attempts encountered a PostgreSQL fixture timeout and Windows
standby interruptions. The isolated reruns passed with the same JAR hashes.
Exact 0.4.24 verification

### 0.4.23 verification

The exact 0.4.23 JARs passed 1,858 automated tests, including all 20 PostgreSQL
suites. Windows skipped one symbolic-link check.
The Regional JAR passed 182 checks across two Folia 1.21.11 workers
using MultiRegionDX private API 1.2. The 13 sale checks cover permissions,
hand and bulk sales, menu confirmation, handoff, database-credit failure,
wrong-worker admission, origin recovery and audited cancellation.
Stopped-server checks confirmed four sale credits, both saved inventories
and one synthetic cancellation with zero credit. Standalone passed 12 Folia
smoke checks, eight Paper/Folia receipt scenarios, and the Paper and Purpur
camera checks. All native runs used Minecraft 1.21.11.
Earlier runs retained in the evidence include a transfer-message assertion
mismatch, a Windows sleep interruption, and a refused case write. The
completed checks used the same JAR hashes.
Exact-artifact evidence

The [Regional guide](MULTIREGION.md#remaining-standalone-features-on-workers)
lists the remaining kit and staff parity work.

### 0.4.22 verification

The exact 0.4.22 JARs passed 1,834 automated tests, including 19
PostgreSQL suites. Windows skipped 1 symbolic-link check. The Regional JAR
passed 169 live checks across two Folia 1.21.11 workers using API 1.2.
The Standalone JAR passed 12 Folia smoke checks plus eight live receipt
scenarios across Paper and Folia 1.21.11. Those scenarios covered ordinary
and disabled native saves for SQL sales, kit delivery, and kit XP upgrades.
Standalone camera checks also passed on Paper and Purpur 1.21.11.
An existing file-transaction crash probe timed out during overlapping tests.
Its suite passed on retry using the same compiled sources.
The first Regional run timed out at a saved-spawn menu check. The
unchanged Regional JAR passed on a fresh run.
The [Regional guide](MULTIREGION.md#remaining-standalone-features-on-workers)
lists the six incomplete command equivalents and other feature differences.

## Historical 0.4.3 evidence

Both 0.4.3 JARs passed package verification and four native smoke checks each
on Folia 1.21.11. The regional smoke used MultiRegionDX API 1.2 with PostgreSQL.
The focused suite passed 115 cases, including 18 PostgreSQL cases. A Windows
symbolic-link test was skipped because the account could not create the links.

### Beta checkpoints

The prior 0.4.3-beta.7 regional build added exact-invitation TPA approval and
cross-worker RTP search through the API 1.5 SDK. It passed 115 automated tests
including 18 PostgreSQL tests. Windows skipped one symbolic-link test.
Its exact regional JAR passed 56 native checks and eight saved-data checks
on two Folia 1.21.11 workers running API 1.2. These counts apply to that build.

The prior 0.4.3-beta.6 regional build fixed queued TPA cancellation and checked
target availability during countdown. It added optional password-file support
and improved worker status. It passed 56 native, eight saved-data and three
TLS checks within its source-controlled API 1.2 scope.

The prior 0.4.3-beta.4 standalone build added configurable report rate
limiting, a staff report inbox and permission-gated visits to online subjects.
It fixed stale sell quotes and the reload retry button. Its exact standalone
JAR passed 13 native checks on Folia and Purpur 1.21.11.

[0.4.3-beta.3](FULL_AUDIT_2026-11-18.md) fixes kit command reward review and discard,
chat and AFK session cleanup, stale player callbacks, and regional JAR version
metadata. It passed 1,513 automated tests, 93 native feature checks across Folia,
Paper, Purpur and Spigot 1.21.11, 12 console checks on Paper and Folia 26.2,
plus 51 regional and eight saved-data checks.
The Folia load investigation traced a retained disconnected player to the server's
native name index and reproduced a retained player with all plugins removed.
The audit records the behavior and the limits of the load and compatibility tests.

[0.4.3-beta.2](FULL_AUDIT_2026-11-14.md) fixes the sudo authorization escape,
private-message spy redaction, disconnect cleanup, and profile durability issues
from the November 14–15 audit. The full Gradle suite passed 1,501 tests. Native
tests covered the four 1.21.11 platforms, Paper and Folia 26.2 console operations,
and two regional Folia workers. The audit includes a Folia reconnect workload,
actual Windows sharing-lock recovery, and verification limits.

[0.4.3-beta.1](DEVELOPMENT_VERIFICATION_2026-11-08_BETA_FIXES.md) closes B1–B11 from the
[November 6 audit](FULL_AUDIT_2026-11-06.md). **1,493 automated tests** passed across 158 suites, including 34 new regression cases and real PostgreSQL, with no failures or skips. The exact standalone JAR passed 144 native checks across Folia, Paper, Purpur and Spigot 1.21.11 with LuckPerms, plus 14 Folia checks with real PlaceholderAPI 2.12.3. The exact regional JAR passed 51 two-worker Folia/Velocity checks and 8 stopped-data checks.
Earlier unclosed requirements keep their original scope. In particular, this beta
does not explain the earlier Paper regional home-confirmation timeout or certify
cross-backend TPA, the full version matrix, long-duration load, or rendered client checks.

## Earlier release evidence

The [0.4.2 shared-warps checkpoint](DEVELOPMENT_VERIFICATION_2026-11-04_REGIONAL_WARPS.md)
adds optional shared regional warps: the typed provider, fenced/idempotent staff
edits, configurable live menus and atomic final revision/travel admission. It
also removes redundant remote directory lookups from same-backend TPA labels.
All 1,459 automated tests, 100 scoped standalone native groups, three loading
safeguards, 153 regional groups (51 each on Folia/Paper/Purpur 1.21.11) and 24
stopped-data checks passed on the final obfuscated artifacts. The first Paper
attempt timed out opening home-set confirmation before any mutation; its
unchanged-artifact full repeat passed, but the cause is still unexplained and
remains a concrete L1 diagnostic follow-up. No fix for that observation is claimed.
Cross-backend TPA, other regional stateful adapters, automatic YAML migration,
general entry routing and full platform/version/feature/load/transfer-crash/client
acceptance remain open. Regional settings require restart. Completed standalone
evidence below stays closed within its original scope.

The [0.4.1 shared-homes checkpoint](DEVELOPMENT_VERIFICATION_2026-11-04_REGIONAL_HOMES.md)
closes the optional shared regional homes adapter within its recorded scope:
real typed provider, fenced/idempotent SQL edits, confirmations, rename, limits,
stale-menu protection and cross-worker home travel. All 1,442 automated tests,
96 scoped standalone native groups, three loading safeguards, 39 real regional
groups and stopped home/receipt/inventory checks passed. The first cluster
attempt's TPA lookup refusal during Redis retries remains recorded; a quiet
unchanged-artifact rerun passed. This is not startup-load or general capacity
qualification. At 0.4.1, warps, kits, economy and other standalone stateful services
were inactive on workers; cross-backend TPA, YAML-home migration, general entry routing
and full network/version/load/client acceptance remain open. Existing completed
standalone evidence below stays closed within its original scope.

The [0.4.0 regional checkpoint](DEVELOPMENT_VERIFICATION_2026-11-02_MULTIREGION.md)
adds separate standalone/regional artifacts and the coordinated boundary-hash
hotfix. Its 1,428 automated tests, 96 scoped standalone native assertions, three
negative loading checks and 24 real two-worker Folia/Velocity transfer assertions
passed, including durable marker/fence/cooldown and saved-inventory checks.
At 0.4.0 workers were limited to travel/time and same-backend TPA; its stateful
adapters, cross-backend TPA and general entry routing were unfinished. The
optional homes adapter is added in 0.4.1 above. The earlier standalone
L1/L3/L4/H1/H2 scopes remain separate. This does
not close the complete version/load/rendered/audio or transfer-crash matrix.

The preceding [0.3.5 Time checkpoint](DEVELOPMENT_VERIFICATION_2026-10-30_TIME.md) adds three
standalone world-time commands, with 1,389 automated tests and 96 scoped native
assertions passing on the four 1.21.11 platforms. This is a partial response to
the new October 30 request. Regional integration was not part of that artifact;
the later owner-approved implementation and coordinated hotfix are scoped above.

The [0.3.4 audit-corrections checkpoint](DEVELOPMENT_VERIFICATION_2026-10-19_AUDIT_CORRECTIONS.md)
closes the seven concrete findings from the historical
[October 19 audit](FULL_AUDIT_2026-10-19.md): vanish bypass revocation, spectator-off
exceptions, invalid name colours, legacy RGB bypass, disabled-Utility god effects,
curated chat warp discovery and Hub's Warps dependency. It also fixes the native-
discovered enchantment API linkage defect in success and completion; the report
explicitly corrects the earlier smoke predicate's missed linkage error.
The final exact obfuscated artifact passed 1,367 automated tests including actual
PostgreSQL, 244 native assertion groups in eight Folia/Paper/Purpur/Spigot 1.21.11
runs with real LuckPerms and 24/24 stopped-database checks. Negative/positive,
deferred-change and distant-Folia-viewer checks are included. These findings are
closed within L1; no new vague workstream is added. L1/L3/L4/H1/H2 and the other
explicit audit risks do not become complete from this scoped verification.
The [all-command inventory](COMMAND_AUDIT_0_3_3.md) remains a historical snapshot,
not a relabelled full-feature pass for the new artifact.

The [0.3.3 warp-consistency checkpoint](DEVELOPMENT_VERIFICATION_2026-10-19_WARP_CONSISTENCY.md)
closes the two warp refresh/discovery gaps recorded in 0.3.2: committed bulk
imports refresh open menus, and regular completion respects destination access
and listing policy. Staff deletion remains separately privileged and can manage
all saved IDs. All 1,330 automated tests passed, including PostgreSQL. The exact
public JAR passed 24 native assertion groups on each of Folia/Paper/Purpur/Spigot
1.21.11 with real LuckPerms grant/revocation checks and 24/24 stopped-database
checks. Existing owner/setup/reload/maintenance/kit/sale regressions also passed.
This closes those changed paths, not L1/L3/L4/H1/H2 or the full version matrix.

The [0.3.2 owner-workflow checkpoint](DEVELOPMENT_VERIFICATION_2026-10-17_OWNER_WORKFLOWS.md)
closes the reported setup/reload/IGN-maintenance/live-warp workflows within its
documented scope. All 1,319 automated tests passed, including PostgreSQL. Scoped
native workflows passed on Folia/Paper/Purpur/Spigot 1.21.11, with 24/24 stopped
database checks. The owner guide explains prerequisites, separate command flags
and reviewed visual adoption. Its bulk-migration refresh and regular-completion
discovery gaps are addressed in 0.3.3 above. Destination names are not authentication
secrets; typed travel still requires the appropriate enabled/permission gates.
No new broad workstream is added, and L1/L3/L4/H1/H2 do not become complete solely
from these changed-path checks.

The [0.3.1 audit/kit checkpoint](DEVELOPMENT_VERIFICATION_2026-10-16_AUDIT_FIXES.md)
fixes all eight reproduced debug-audit findings and adds kit ownership, validation
and current-name reward hardening. Its final automated run passed 1,305 tests
without failures or skips. Exact native checks and remaining limits are recorded
separately; this closes those findings, not the entire feature/version/load matrix.

The preceding [0.3.0 visual checkpoint](DEVELOPMENT_VERIFICATION_2026-10-16_VISUAL_REVAMP.md)
adds the Lime + Aqua redesign and reviewed adoption preset. Its 1,288 tests and
204 selected native 1.21.11 menu views do not certify rendered-client/audio quality,
every feature/state, load capacity or the full requested version range.

The preceding packaged 0.2.16 checkpoint is available for private/disposable testing on the
named 1.21.11 platforms, with the built-in economy. It is not necessary to wait
for every optional integration or a universal memory/security guarantee before
testing it. Back up the plugin and native player data together.
0.2.16's shared travel-menu protections/direction text passed 1,277 automated
tests and scoped native menu/core checks on all four 1.21.11 platforms, with
independent state and 24/24 database checks. See [current verification](DEVELOPMENT_VERIFICATION_2026-10-16_TRAVEL_MENUS.md).
0.2.15 fixes multiword/private nickname lookup and actual maximum-health display.
Its four-platform native delta/core runs and 536 namespaced command denials passed;
see [preceding verification](DEVELOPMENT_VERIFICATION_2026-10-16_COMMAND_COVERAGE.md).
0.2.14's deferred glow/sudo/inspect fixes passed automated and scoped native checks;
see [exact-artifact verification](DEVELOPMENT_VERIFICATION_2026-10-15_STAFF_ACTIONS.md).
The unchanged 0.2.14 JAR subsequently passed the remaining nine-case recovery matrix on
all four platforms (36 native scenarios); see [recovery verification](DEVELOPMENT_VERIFICATION_2026-10-15_RECOVERY_MATRIX.md).

## Local acceptance scope

| ID | Status | Evidence |
|---|---|---|
| L1 | Shared command and permission coverage complete for 0.4.30. | [123-command inventory](COMMAND_AUDIT_0_4_30.md), 490 routing tests, full regression and scoped native gameplay/GUI cases. Individual argument combinations and every possible native failure remain outside exhaustive coverage. |
| L3 | Requested released-version matrix exercised for 0.4.30. | [Exact 13-build Standalone and supported Regional result matrix](AUDIT_2026-12-18_SCALE.md#full-0430-regression-and-version-matrix). The upstream Regional dependency rejects alpha/beta server builds as recorded. |
| L4 | Reproducible local sustained-workload and retention baseline completed. | [Native and PostgreSQL scale results](AUDIT_2026-12-18_SCALE.md), including measured peak clients, durations, transaction conservation, transfer outcomes and post-disconnect heap samples. Real fleet scale remains deployment-specific. |

L1 progress on October 16: the [0.2.15 versioned inventory](COMMAND_COVERAGE_0_2_15.md)
now records all 117 actual bindings, 17 aliases and 14 GUI families. All 466
shared installation/routing/permission/module/command-switch tests passed. Full
implementation/GUI acceptance remains open; mocked handler routing is not feature
success. The [0.2.15 verification](DEVELOPMENT_VERIFICATION_2026-10-16_COMMAND_COVERAGE.md)
records concrete nickname privacy/lookup and health-display fixes plus passing
four-platform native deltas, 536 namespaced denials and core regressions. The
reviewed binding contract catches handler/module/permission/alias drift, but does
not turn mocked routing into feature acceptance. Previously completed L2 evidence
stays closed.

L1 further progress in 0.2.16: warps/RTP/TPA now have 23 direct shared-selector and
four command-to-selector tests, plus five named native menu groups on each of
the four fixtures. They cover owner binding, one-task admission, normal gestures,
queued/reload/access checks, immutable warp snapshots and direction/reviewed TPA
callbacks. Existing passing rows remain complete within that scope. These tests
do not close all remaining GUI workflows, repeat every native RTP terrain case,
or remove L3/L4/H1/H2; no new vague workstream is introduced.

Spigot **fresh generation** is a known capability limit under L3/L4, not a hidden
asynchronous API waiting to be enabled. The supported guarded path requires fully
pregenerated destination neighborhoods and margins. Cold generated Overworld/
Nether/End RTP passed in 0.2.11. Removing that requirement needs representative
native I/O/generation evidence without long stalls/client timeouts; longer client
timeouts alone do not count as a fix.

## Host/client checks — not locally fixable plugin features

| ID | Check | Status |
|---|---|---|
| H1 | Actual Pterodactyl stop/save/relaunch/reconnect | The local external-supervisor path has historical evidence. The user's actual Wings/host relaunch policy is not verified. No credentials or panel action are assumed; the user requested local testing for now. |
| H2 | Rendered GUI/text and audible sound review | Protocol tests verify menus, content and actions, not client rendering or sound quality. No completed visual/audio acceptance is claimed. |

These checks stay visible, but are not reintroduced as fresh code tasks after an
unrelated local test. See [restart setup](RESTART.md) and [visual presentation](PRESENTATION_UPGRADE.md).

## Optional integrations — not blockers for built-in SQLite economy

- External balance-provider interruptions through Vault/VaultUnlocked require the
  actual provider and an idempotency/reconciliation contract. The user chose
  **built-in only**, so this is outside that deployment's acceptance scope.
  Vault/VaultUnlocked are bridges, not balance stores.
- Actual PostgreSQL ledger concurrency/backup/restore has passing evidence.
  Native shared-server/network-interruption qualification is still required before
  claiming a tested PostgreSQL network deployment on the final artifact.
- A live Discord channel and other integration-specific checks are separate from
  the implemented durable moderation outbox/mock-HTTP tests. Without credentials,
  no live-channel delivery is claimed.

## Completed work — keep closed within its recorded scope

- **L2 — named sale/recovery matrix:** 0.2.14 passed nine scenarios on each of the
  four 1.21.11 platforms: missing/malformed/unknown/wrong-owner receipts,
  REVIEW/CANCELLED/PREPARED, actual pre-removal disconnect with a fresh retry, and
  failed recovery followed by verified process termination/restart/two logins.
  Independent saved-database/native-NBT checks verify exact retained custom items,
  one credit per eligible sale, unchanged original rows/staff audit and restored
  fixture baselines. The negative states are explicitly seeded; the restart is
  after a failed recovery credit, not every SQL instruction or physical power loss.
  See [exact scope and evidence](DEVELOPMENT_VERIFICATION_2026-10-15_RECOVERY_MATRIX.md).
- Deferred glow/sudo/inspect authorization, ownership and actor replies, including
  private-view access recheck. 0.2.14 passed 763 tests and all four 1.21.11 native
  staff/core regressions; real LuckPerms/Folia passed 16 queued revocations.
- Atomic built-in SQL transfers and sale completion, cross-server sale admission,
  reviewed/audited PREPARED cancellation, bounded administration workers.
- Home/warp/spawn commit-before-success; staged profile metadata, safe legacy APIs,
  active-playtime checkpoints and retryable failure handling.
- Native blocked home/profile writes, fresh retry and confirmed-save process-stop
  recovery on all four 1.21.11 platforms, with two logins and cleanups:
  [0.2.13 file durability](DEVELOPMENT_VERIFICATION_2026-10-15_FILE_DURABILITY.md).
- Full/custom-inventory receipt-versus-intent process crash, PREPARED intent-write
  failure and ITEMS_SAVED credit-write failure on Paper/Folia, exact retained
  metadata and no repeated credits:
  [0.2.11](DEVELOPMENT_VERIFICATION_2026-10-15_RELIABILITY.md),
  [0.2.12](DEVELOPMENT_VERIFICATION_2026-10-15_BOUNDARIES.md).
- Real non-OP LuckPerms storage cancellation revocation during blocked I/O:
  [0.2.13](DEVELOPMENT_VERIFICATION_2026-10-15_STORAGE_ADMISSION.md).
  Earlier contextual cross-region utility and speed-I/O revocations:
  [0.2.10](DEVELOPMENT_VERIFICATION_2026-10-14_GATES.md).
- Maintenance/IP policy, tpaauto, persistent independent speeds, audited
  clearhistory, trusted kit command rewards, case GUI and durable moderation
  Discord outbox. Their documented scope/limits are retained in the
  [historical checklist](ACCEPTANCE_HISTORY_2026-10-15.md).
- Scoped four-platform core regressions, database integrity checks and short
  region-separated workloads; these are evidence, not large-network capacity claims.

Historical exact-artifact evidence is retained, not silently relabeled as a fresh
test of later JARs. Proportionate regression is required when affected code changes.

## Operational limits, not endless tasks

No plugin can atomically commit Minecraft inventory, a separate SQL store and an
arbitrary external provider in one transaction. Never restore inventory/balances
independently or blindly retry uncertain outcomes; retain recovery evidence.
Physical power-loss behavior and every machine-instruction boundary are not
certified by process-kill tests.

Keep deliberate Folia restrictions until a safe implementation exists. Sudo and
trusted kit rewards also depend on the downstream command's own Folia safety.
Permission providers do not offer an atomic cross-region authorization/mutation
transaction; use owner-thread checks and bounded freshness, not a universal claim.
See [Folia boundaries](FOLIA.md) and [storage recovery](STORAGE_RECOVERY.md).
