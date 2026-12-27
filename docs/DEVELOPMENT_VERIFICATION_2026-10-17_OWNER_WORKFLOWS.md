# EssentialsDX 0.3.2 — owner workflow fixes

Work started October 16 and continued October 17, 2026. This is a scoped debug,
implementation and regression audit, not a claim that every possible bug is gone.

## Exact artifact

- Public filename: `EssentialsDX-0.3.2.jar`; metadata `0.3.2-SNAPSHOT`, Java 21.
- SHA-256: `2d8e51301ad7c877d19777b289e5af59a18084cf78d5751f604f4c423ee4b4fa`.
- Size: **15,818,280 bytes**.
- Rename-only obfuscation: **272 implementation classes**. Resources/notices and
  public entry points remain preserved; no sources or mapping are packaged.
  JVM bytecode cannot be made impossible to reverse engineer.
- A separate three-class public-API consumer compiles against this exact
  obfuscated JAR and Spigot API only, not the normal build's source/classes.
- Prior public artifacts and evidence remain untouched.

## Findings and corrections

| Finding | Correction |
| --- | --- |
| Setup selections appeared enabled without being applied | Distinguish **Active now** from **Selected**, put **Review & Save** on every settings page, then require explicit Apply and show a saved result. A selected module is intentionally a draft until committed. Tests verify all 27 module switches can publish while preserving individually disabled commands. |
| Missing prerequisites made setup module saves fail opaquely | Discord cannot be selected ON without its required private webhook; explain the exact key before adding an unsavable choice. Other modules remain selectable. Enabling a module does not grant permissions, configure proxy destinations, or change startup-only economy providers. |
| In-game reload required typed confirmation | `/edx reload` opens a spacious owner-bound review with green Apply/red Cancel concrete, path-only change cards, restart notices, validation errors and retry. Legacy player preview/confirm forms also open it. Console keeps text preview/confirm. |
| Reload could appear not to change permission messages | Refresh Bukkit's cached permission-denial text after configuration publication on the global scheduler. Native denial checks use an unprivileged account. |
| Enabled modules falsely reported disabled | Separate command-disabled diagnostics name the command's file/key. Read both gates from one published YAML snapshot instead of mixing revisions. `/craft` uses `commands.workbench`, not `commands.craft`. |
| Maintenance required a UUID | Add durable, audited, case-insensitive IGN entries, including players who have never joined. Commands accept IGN directly; optional UUID entries remain. IP bans still take precedence. |
| Open warp menus retained old destinations/settings | Subscribe only open warp views to successful committed location changes and configuration publication. Refresh on the viewer's owner, coalesce updates, clean up closed/quit views, and never replace a newer unrelated GUI. Navigation/manual refresh read the live library. |
| Rapid saves could lose a refresh signal during rebuilding | A change generation detects commits arriving while a view is being rebuilt and queues one follow-up for the newest view. A deterministic regression exercises this race. |
| Warp artwork/access were too limited | Add per-destination material/name/lore/order/enabled/permission options, unlisted/locked policies, centered small menus, clear empty state, manual refresh and spacious lime/aqua defaults. Typed travel also enforces the destination gate and rechecks the reviewed location during warm-up. |

The new reload GUI preserves single-use, owner, permission, revision and disk
checks. Validation/backups run off region threads; there is no new repeating
player/entity scan. Parsing failures keep the last-good snapshot. Another owner's
independent preview does not invalidate a GUI, but another applied change does.
The palette uses small caps, explicit action labels and spacing; color is not the
only instruction. This applies UI/UX design guidance to native inventory controls,
not to a claimed rendered-client inspection.

## Automated verification

**1,319 tests in 130 suites passed, with zero failures/errors/skips.** The final
build, obfuscated packaging verification and coverage-report generation completed
successfully. The actual loopback PostgreSQL integration passed; its local service
was stopped afterward. All seven direct owner-workflow regressions passed,
including the deterministic commit-during-warp-rebuild case.

The first full pass ran 1,318 tests with one failure: the presentation contract
still expected 15 menu files rather than 16 after adding reload-menu.yml. That
assertion was updated; the rapid-commit refresh regression was added before the
final rebuild. Preliminary failures remain preserved, not relabeled as passes.

Private evidence: `private/acceptance-20261016-owner-workflows/`. This includes
phase-specific XML/HTML reports, build logs, protocol traces, native server logs,
the API consumer and the exact-input/publication verifier. The source manifest
covers source/resources/build inputs, not changing documentation/evidence files.

All **363 source/resource/build inputs** match the final build mirror. The public
JAR, private frozen copy and every successful native fixture share the SHA above.
The exact-input fingerprint and server build identities are recorded in
`final-verification.json`; cleanup evidence confirms ports 25592–25595 and 55439
closed, with all four native servers and the PostgreSQL service stopped.

## Native test boundaries

Fresh loopback-only fixtures copy existing binaries/terrain without playerdata,
stats or advancements. They use the built-in SQLite economy and Minecraft
**1.21.11**. Namespaced commands avoid unrelated command ownership conflicts.

Checks exercise setup activation, admin enable/disable, real crafting access,
committed warp create/delete refresh, configurable card reload, red cancellation,
rapid green confirmation, file-specific rejection/retry, cached permission text,
kit delivery, rapid-confirm sales and never-joined name-based maintenance access.
Stopped databases are checked for integrity/foreign keys, the retained allowlist,
its audit, exact sale balance and absence of unresolved sales.

| Exact JAR, Minecraft 1.21.11 | Assertion groups | Clean process exit | Database integrity/FK checks |
| --- | ---: | --- | --- |
| Folia | 20 passed | 0 | 6/6 passed |
| Paper | 20 passed | 0 | 6/6 passed |
| Spigot | 20 passed | 0 | 6/6 passed |
| Purpur | 20 passed | 0 | 6/6 passed |

Groups include completion/accounting/integrity assertions, not 20 independent
features or rendered menu reviews. Each successful fixture ends at exactly $300
from its three-diamond sale, with no unresolved sales, maintenance OFF and only
`dxpersistent` remaining in the audited SQL name allowlist. No live integration
or current-artifact full command/version/load test is implied.

Initial parallel Paper/Folia cold starts exceeded the fixture deadlines before
player testing; their queued shutdowns also did not complete. Only those exact
owned disposable JVMs were force-stopped, with evidence retained. Subsequent
workflow runs use one native server at a time and a longer cold-start deadline.
Preliminary client runs were also corrected for delayed welcome/result windows,
small-caps lore comparisons, and retry predicates incorrectly accepting the old
error screen's cached items. Native Brigadier can hide a command before Bukkit's
custom denial message executes; the harness separately tests native rejection and
uses an authorized sudo/Player.performCommand route to test Bukkit's cached denial
text on Spigot. Paper-family routing can silently reject that API call before the
legacy message is reached; those fixtures must retain native permission rejection
and must not open a workstation for the unprivileged target. Cached-text refresh
is regression-tested, not claimed as visible native feedback on every platform.
These preliminary failures remain recorded, not successful workflow results
or evidence of live-server changes. The corrections do not relax plugin access,
reload validation, sale accounting or database-integrity assertions.

## Upgrade and use

1. Stop the server and back up the plugin plus matching native player data.
   Replace the old JAR; never install both versions side by side.
2. `/edx setup` → Modules → select → **Review & Save** → **Apply**. Wait for the
   saved acknowledgement. Permissions and individual command flags stay separate.
3. `/edx reload` → review → green Apply or red Cancel. Reload updates managed
   configuration, not the running JAR or live location/economy/player-data files.
4. `/maintenance allow YourName` works before first join. Allow yourself before
   activating it in game; OP alone does not bypass the pre-login rule.
5. Customize `modules/warps/menu.yml`. Use `/setwarp`/`/delwarp` for coordinates.
   Existing customized artwork is preserved; use the reviewed setup appearance
   preset or merge desired settings to adopt the latest defaults.

The [owner guide](OWNER_WORKFLOWS_0_3_2.md) documents complete examples and limits.
Name access follows the IGN, not the account after rename; remove obsolete names.
File-based allowlists must be edited in YAML, not removed by the SQL command.
Offline/proxy deployments still need secure authentication/routing.

The finite [release checklist](RELEASE_GATES.md) remains: full 1.21.11–26.2 feature/
version acceptance, sustained load, actual host relaunch and rendered/audio checks
are not certified by this focused run. Spigot fresh-generation RTP remains guarded
and requires pregeneration. No short pass proves zero memory leaks, no security
defects under every deployment, or a subjectively perfect visual rating.
Live refresh covers warp CRUD; legacy bulk migration/load paths still require
manual Refresh/reopen and are not counted as event-driven acceptance here.
Destination gates restrict travel; hiding locked menu cards is not a promise to
conceal saved IDs from command tab-completion. These limitations remain explicit.
