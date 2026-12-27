# Platform and Minecraft version support

EssentialsDX targets modern Bukkit-derived servers. It does not inherit EssentialsX's historical version range merely by adding equivalent feature categories. Its native workstation APIs require a modern server. No 1.8–1.20 compatibility is claimed.

## Release 0.4.30

Use Java 21 for 1.21.11 and Java 25 for 26.x. The locally verified
0.4.30 release covers the
following published server builds in the requested range.

| Server | 1.21.11 | 26.1.1 | 26.1.2 | 26.2 |
|---|---|---|---|---|
| Paper Standalone | Native pass | Native pass (alpha) | Native pass | Console and official Minecraft client pass |
| Folia Standalone | Native pass | No published build | Native pass | Console pass (beta) |
| Purpur Standalone | Native pass | No published build | Native pass | Console pass |
| Spigot Standalone | Native pass | Updated 26.1-series build | Native pass | Console pass |
| Paper Regional | Worker and mixed load pass | Dependency refuses available alpha builds | Worker pass | Worker pass |
| Folia Regional | Two-worker load pass | No published build | Worker pass | Dependency refuses available beta builds |
| Purpur Regional | Worker and mixed load pass | No published build | Worker pass | Worker pass |

The 26.1 initial release and 26.1.1 client-only patch use the available
updated server distribution for the 26.1 family. Regional requires the
MultiRegionDX worker API and its platform compatibility rules. Use Standalone
on Spigot. Independent native CraftBukkit and Minecraft 26.3 acceptance
are outside the requested release matrix.

The [scale audit](AUDIT_2026-12-18_SCALE.md) documents exact server hashes,
startup and command scope, the complete local regression, 48-client mixed
Regional and 32-client Standalone workloads, and native Minecraft 26.2
rendered-game evidence. Use the safe pregenerated RTP policy on Spigot.

## Historical checkpoints

For the prior checkpoint, see [0.4.2 verification](DEVELOPMENT_VERIFICATION_2026-11-04_REGIONAL_WARPS.md):
1,459 automated tests passed without failures/errors/skips. The exact standalone
JAR passed 100 scoped native groups across Folia/Paper/Purpur/Spigot **1.21.11**
with real LuckPerms. The exact regional JAR passed 51 groups each on real two-worker
Folia, Paper and Purpur **1.21.11** setups through Velocity with PostgreSQL/Redis
(153 groups total), plus 24 stopped-data checks. Three negative loading cases
passed. A first Paper home-confirmation timeout remains unexplained; its unchanged-
artifact/original-probe full repeat passed. This adds optional shared warps and
scoped Paper/Purpur regional evidence, not full network/startup-load qualification.
Cross-backend TPA, other regional stateful adapters, the complete requested
1.21.11–26.2 platform/feature/load/transfer-crash matrix and rendered/audio checks
remain unfinished. Spigot uses the standalone variant.

For the preceding checkpoint, see [0.4.1 verification](DEVELOPMENT_VERIFICATION_2026-11-04_REGIONAL_HOMES.md):
1,442 automated tests passed without failures/errors/skips. The exact standalone
JAR passed 96 scoped native groups across Folia/Paper/Purpur/Spigot **1.21.11**
with real LuckPerms. The exact regional JAR passed 39 groups through two Folia
1.21.11 workers and Velocity with actual PostgreSQL/Redis, plus stopped-home and
inventory checks. Three negative loading cases passed. The retained first cluster
attempt failed on a region lookup during Redis connection retries; the quiet
unchanged-artifact rerun passed. This adds optional shared homes, not complete
regional Paper/Purpur or startup-load qualification. The full requested version/
feature/load/transfer-crash and rendered/audio matrix remains unfinished.

For the preceding checkpoint, see [0.4.0 verification](DEVELOPMENT_VERIFICATION_2026-11-02_MULTIREGION.md):
1,428 automated tests passed without failures/errors/skips. The standalone JAR
passed 96 scoped time/permissions/reload/menu assertions on Folia/Paper/Purpur/
Spigot **1.21.11** with real LuckPerms. The regional JAR passed 24 real travel
assertions through Velocity and two Folia 1.21.11 workers with the matching beta5
runtime and coordinated control-plane boundary hotfix. It is a travel/time preview;
Paper/Purpur regional acceptance, the complete 1.21.11–26.2 feature/version matrix,
load, transfer-crash and rendered/audio acceptance remain unfinished. Spigot uses
the standalone variant. These checks do not extend the claimed version range.

For the earlier warp-consistency checkpoint, see [0.3.3 verification](DEVELOPMENT_VERIFICATION_2026-10-19_WARP_CONSISTENCY.md):
1,330 tests passed without failures/errors/skips, including PostgreSQL. The exact
obfuscated JAR passed 24 native assertion groups per platform on all four
**1.21.11** fixtures with real LuckPerms 5.5.87, including bulk-import menu refresh,
destination completion gates, live permission grant/revocation and owner/core
regressions. All 24 stopped databases passed integrity/FK checks. This does not
extend the version range or certify every feature, load or rendered/audio QA.

For the preceding owner-workflow checkpoint, see [0.3.2 verification](DEVELOPMENT_VERIFICATION_2026-10-17_OWNER_WORKFLOWS.md):
1,319 tests passed without failures/errors/skips, including PostgreSQL. The exact
obfuscated JAR passed setup/admin activation, GUI reload/cancel/error/retry, live
warp updates, IGN maintenance and kit/sale regressions on all four **1.21.11**
fixtures. All 24 stopped databases passed integrity/FK checks. This does not
extend the version range or certify every feature, load or rendered/audio QA.

For the preceding audit/kit checkpoint, see [0.3.1 verification](DEVELOPMENT_VERIFICATION_2026-10-16_AUDIT_FIXES.md):
1,305 tests passed with zero failures/errors/skips, including PostgreSQL. Native
regressions use the exact obfuscated JAR on the named 1.21.11 fixtures. This does
not extend the version range or certify all features, load or rendered/audio QA.

For the preceding visual checkpoint, see [0.3.0 verification](DEVELOPMENT_VERIFICATION_2026-10-16_VISUAL_REVAMP.md):
1,288 tests and 204 selected native menu views passed on all four **1.21.11**
fixtures. All 24 stopped databases passed integrity checks. This does not expand
the supported-version claim or establish rendered-client/audio or load acceptance.

Preceding [0.2.16 verification](DEVELOPMENT_VERIFICATION_2026-10-16_TRAVEL_MENUS.md):
all four 1.21.11 fixtures passed scoped travel-menu packet/gate/direction/reviewed-
request checks, cancelled warm-ups and economy/home/workstation regressions.
Independent original-state and 24/24 database checks passed. This is not a new
RTP terrain/completion run, crash run or rendered-client review. Full feature/
version/load acceptance remains open.

Earlier [0.2.15 verification](DEVELOPMENT_VERIFICATION_2026-10-16_COMMAND_COVERAGE.md):
all four 1.21.11 fixtures passed scoped nickname/privacy/modified-health checks,
536 unprivileged namespaced canonical/alias denials and economy/home/workstation
regressions on the frozen JAR. The [coverage inventory](COMMAND_COVERAGE_0_2_15.md)
separates shared command gates from unfinished full feature/GUI acceptance.
Earlier [0.2.14 verification](DEVELOPMENT_VERIFICATION_2026-10-15_STAFF_ACTIONS.md)
records scoped glow/sudo/inspect and core regressions. Folia passed real non-OP LuckPerms revocations across separate regions,
including the new staff actions. Complete version/feature acceptance remains open.
The unchanged 0.2.14 JAR also passed [nine named recovery scenarios per platform](DEVELOPMENT_VERIFICATION_2026-10-15_RECOVERY_MATRIX.md),
including pre-removal disconnect and restart after recovery-credit failure. This
adds exact-artifact evidence for those 36 cases, not the complete version matrix.
Earlier [0.2.13 verification](DEVELOPMENT_VERIFICATION_2026-10-15_STORAGE_ADMISSION.md)
records bounded storage administration and permission revocation during blocked
SQL. Its [file-durability follow-up](DEVELOPMENT_VERIFICATION_2026-10-15_FILE_DURABILITY.md)
passed failed home/profile writes, retry and acknowledged-save process-stop
recovery on all four 1.21.11 platforms. Those failure-boundary results belong to
that unchanged 0.2.13 JAR, not a new crash test of 0.2.14.
Earlier [0.2.12 verification](DEVELOPMENT_VERIFICATION_2026-10-15_BOUNDARIES.md) records:
Paper/Folia each passed two additional native full-inventory SQL-failure/process-
crash boundaries and reviewed sale cancellation; all four 1.21.11 platforms passed
economy/home/workstation regressions. Complete version/feature acceptance remains open.
Earlier [0.2.11 verification](DEVELOPMENT_VERIFICATION_2026-10-15_RELIABILITY.md) records:
all four 1.21.11 fixtures passed scoped economy/home/workstation regressions;
Spigot passed cold generated three-dimension RTP with titles, Paper/Folia passed
full-inventory native crash recovery, and a ten-minute Folia workload passed.
Actual PostgreSQL ledger concurrency and backup/restore also passed. Earlier
[0.2.10 verification](DEVELOPMENT_VERIFICATION_2026-10-14_GATES.md) records
exact-artifact 1.21.11 Folia real LuckPerms/queued revocation, Folia/Purpur sale
edge cases and default command denials, and broader Purpur native regressions passed.
The historical [0.2.9 verification](DEVELOPMENT_VERIFICATION_2026-10-09_RELIABILITY.md)
covers Paper/Folia reliability flows and guarded Spigot travel;
[0.2.8 verification](DEVELOPMENT_VERIFICATION_2026-10-05_CASES.md) covers case-GUI/audit/restart.
Prior [0.2.7 verification](DEVELOPMENT_VERIFICATION_2026-10-05_SPEEDS.md) covers
speed/permissions/restart on all four named platforms. None certifies every command
or transfers historical newer-version evidence to the current artifact. The older
[0.2.1 destination verification](DEVELOPMENT_VERIFICATION_2026-09-30_DESTINATIONS.md)
and historical version evidence below remain separately scoped.
The fresh-world Spigot RTP test failed with a client timeout during synchronous
generation; its successful workstation/setup checks do not certify RTP reliability.
0.2.11 fixes cold **generated** chunk loading and passes all three dimensions in
small explicitly generated annuli. It does not fix synchronous fresh generation
or certify representative disk-load performance.
At that earlier checkpoint, the whole requested 1.21.11–26.2 cross-platform
feature matrix remained uncertified.

| Server/Minecraft | Java | Evidence before the new module release |
|---|---:|---|
| Paper 1.21.11 build 132 | 21 | Startup, commands, workstations, economy/storage and integration checks |
| Folia 1.21.11 build 14 | 21 | Startup, scheduler checks and four-client multi-region command soaks |
| Spigot 1.21.11, BuildTools output 4598 | 21 | Startup, diagnostics and all six workstation screens |
| Purpur 1.21.11 build 2568 | 21 | Startup, diagnostics and all six workstation screens |
| Paper 26.2 build 121 | 25 | Historical startup smoke check, not complete feature acceptance |
| Folia 26.1.2 build 8 | 25 | Historical startup smoke check, not complete feature acceptance |
| Standalone CraftBukkit | Server-dependent | Not independently acceptance-tested |
| Final 26.3 / other builds | Server-dependent | Not certified; availability is not inferred from a requested version number |

The new module build has a separate [evidence record](MODULES_RELEASE.md). On September 9 it passed native kit capture/editor/delivery/overflow/tier-preview checks on Paper and Folia 1.21.11, and startup/diagnostic/shutdown checks on all six named fixtures above. The newer-server checks are not full feature acceptance. Historical checks above do not automatically certify newly added Kits, Signs or Discord.

Paper and Folia use their correct entity/region scheduling paths; Spigot and Purpur use the conventional Bukkit scheduler. The Folia declaration permits loading but is not a certification that arbitrary companion plugins are thread-safe. Existing cross-player limitations remain documented in `FOLIA.md`.

Upgrade server builds and plugins on a copy of the world first. Never downgrade item/player data from a newer Minecraft release without a matching backup. Custom component support and native menu behavior are server/client dependent. ViaVersion protocol translation does not expand the server API versions this plugin supports.

Primary references: [EssentialsX project](https://github.com/EssentialsX/Essentials), [EssentialsX module scope](https://essentialsx.net/wiki/modules), [Folia ownership rules](https://github.com/PaperMC/Folia#the-new-rules), [Spigot item API](https://hub.spigotmc.org/javadocs/spigot/org/bukkit/inventory/ItemStack.html). They describe upstream projects/APIs; the local acceptance record is the evidence for this plugin.
