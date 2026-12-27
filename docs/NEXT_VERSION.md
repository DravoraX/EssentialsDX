# EssentialsDX next-version work log

Status: in development, starting 11 September 2026. The previously delivered 0.1.0 JAR is not replaced until a new artifact is built and verified. This is a release checklist, not a claim that all requested work is complete.

## Release scope

| Prompt sections | Work | Status |
|---|---|---|
| 1–3 | Code/scheduler audit; collision-aware home safety and bounded recovery | Collision/recovery implementation and regression tests added; native acceptance and broader audit pending |
| 4 | Configurable, paginated balance leaderboard GUI | Pending; incomplete resource registration removed to prevent startup failure |
| 5, 20 | Clear announcement examples; title/subtitle announcement command | Pending |
| 6, 24 | Setup review snapshots, stale-change protection, reload safety | Snapshot fix implemented and unit-tested; native server validation pending |
| 7–8 | Persistent bounded walk/fly speed controls | Pending |
| 9, 18–19 | Reviewed history clearing, IP bans, private evidence, webhook logging | Staff audit/spy argument redaction implemented; remaining workflows pending |
| 10 | Reusable cooldown/countdown policy and feedback | Existing primitives under review; expansion pending |
| 11–17, 29 | Shared theme/layout, homes/RTP/kits redesign and kit creation | Homes dashboard and initial kit browser/create update implemented; broader GUI/editor/RTP rework incomplete |
| 21 | Optional incoming TPA accept/deny menu | Pending |
| 22 | Persistent maintenance access policy | Pending |
| 23 | Explained modular configuration, defaults and migrations | Incremental with each feature |
| 25–28, 30 | Performance/security/dependency review and full runtime test matrix | Not yet complete; historical results are not new-release evidence |

## Design decisions

The owner's homes screenshot shows an aligned home row with a separate management row. The new dashboard should start with five available home slots for new installations, expand according to configured/permission allowance, and paginate without hiding pre-existing homes after a limit reduction. Bed/block icons remain owner-selectable. Custom head textures are an optional icon source, not a reason to remove understandable labels.

Use red/white titles, white values, gray explanation and green success/action feedback. Do not put all brand colors into every line. Small caps belong to authored headings and labels; names, commands, evidence and item metadata remain literal. Keep stable back/close/navigation controls and visibly separate irreversible actions. The UI/UX skill informed whitespace, semantic colors, labeled icons and explicit confirmations; web/mobile-specific geometry and effects do not apply to native Minecraft inventories.

Kits should open directly and focus on selection, preview and claim. Existing progression data must not be erased; the normal interface should hide optional advanced progression while preserving an explicit compatibility path. Item icons, names, layout and text must remain configurable.

## Confirmed audit findings

- Integer block-only home checks reject legitimate fractional-height support and do not inspect the full standing player footprint.
- Setup captures a runtime revision but compares disk bytes to the previous published snapshot. A disk edit before opening the wizard can therefore cause an endless stale-review rejection until a reload.
- Staff command audit/spy can expose `--evidence` arguments. Redaction within EssentialsDX does not erase vanilla console logs or control other plugins; a separate private input workflow is still required.
- Generic destination menus pack content from slot zero; RTP options can exhaust a fixed inventory. Kit screens contain hardcoded labels/layout and always fill all unused slots. These do not meet the new visual requirements.
- Vault does not provide a standard leaderboard enumeration API. An unsupported provider must be explained, never approximated by expensive offline-player scanning.

## Safety boundaries

No production player data is deleted during development. History removal requires explicit staff review when implemented. All testing uses disposable local fixtures. No real Discord webhook is contacted without separate owner authorization. Existing licence and third-party notices remain intact; a proprietary comment cannot override them. No hidden commands, PIN backdoors or malicious anti-decompilation behavior will be added.

## Verification

New-release evidence will be recorded here as tests complete. No zero-defect, universal-version, load-capacity or rendered-visual claim is made from compilation or old tests.

## September 11 implementation checkpoint

- Homes: five-slot default on new installations, allowance-based expansion, paired bed/dye controls, pagination, reviewed set/delete/rename and stale-location checks. `/home set`, `delete`, `remove`, `rename` preserve individual mutation permissions. Existing direct commands remain available. Legacy `home-material` migrates without replacing an explicit new `entry-material` value.
- Kits: centered small collections, sparse configurable browser, optional progression controls hidden without deleting tiers, access explanations, and `/kit create` with duplicate protection. An existing kit named `create` remains claimable. The editor remains a copy canvas; the full editor redesign is not finished.
- Setup: a validated disk baseline is captured off-thread when opening. File edits that predate opening are listed by path in Review and included on confirmation. Later disk/runtime changes invalidate the draft. Startup-only settings remain deferred. Apply cannot cover a review entry or submit the same draft twice. Settings and spawn storage remain separate commits; a spawn failure after settings save is reported explicitly, not called a full rollback.
- Configuration reads: published files and revision now share a lock-free snapshot. Kit catalog reads no longer take the writer monitor used for YAML parsing, backups and disk writes. A regression test holds that monitor while another thread reads the published kit snapshot, then checks the file/revision pair after an update. This is a targeted contention fix, not a whole-server performance benchmark.
- Appearance: semantic heading/body/action colors supplement existing aliases. The UI/UX review informed whitespace, labeled controls, predictable cancellation and explicit destructive-action review. Native Minecraft visuals have not yet been inspected for this build.
- Documentation: [homes guide](HOMES.md), [kit guide](KITS.md), [command list](COMMANDS.md) and [all permissions](PERMISSIONS.md) updated. Current source declares 106 canonical commands and 180 permission nodes.

The previous `.runtime-tests` server folders and workspace `.toolchains` folder are absent. A portable official Corretto 21 runtime was restored in the Codex temporary area after SHA-256 verification; no system Java install was changed. Builds run from an isolated temporary mirror to avoid OneDrive interference. No new runtime fixtures or EULA acceptance have been invented. Live Paper/Folia, cross-region, visual, restart and sustained-load acceptance remain outstanding.

Test failures found and fixed during this checkpoint: offline GUI registry fixture, outdated expected command list, and an incomplete Baltop validation reference that would have prevented startup. The successful full-suite run after these fixes includes disk-edit/setup, home persistence/CAS, permissions, rapid-click/cancel/drag, kit compatibility and existing storage/economy tests. PostgreSQL's external-database integration test remains skipped without its configured test database. Final build totals are recorded after the last verification run below.

Final checkpoint verification: `test verifyObfuscatedJar` **BUILD SUCCESSFUL**; **307 tests: 306 passed, 0 failures/errors, 1 skipped**. Obfuscation checks passed for 177 renamed internal classes with resources/notices preserved and no source/mapping packaged. All 229 source/resource/test files matched the isolated build mirror before the final build. Development-only artifact: `dist/development-20260911/EssentialsDX-0.1.0.jar`, SHA-256 `3e6bc7b0ed6b996da187af724b8b870ae51911c7ef97c5ab85f26372902eff99`. Matching mapping and XML results are staged privately beside it. Prior delivered JAR SHA-256 remains `1be783837f079a9e5fe738695aae23698bc220bf11827217215b6f03d576e5e7`.

## September 13 safety checkpoint

- Full-footprint, collision-shape support and headroom checks replace integer floor/passability checks. Fractional surfaces, doors, projecting neighbour shapes, fluids, hazards and full-body world-border limits have regression coverage.
- Home-only recovery has documented horizontal/vertical limits and a total candidate budget. It preserves stored homes, orientation and departure history. Exact valid homes avoid collecting recovery surfaces.
- Destination chunk context is preloaded, then loaded/owned checks gate every terrain-read path. RTP checks ownership before its height-map lookup and yields after at most 16 height candidates per callback. Separate callbacks recheck cancellation and ownership.
- Deferred movement rechecks permissions, world identity and player dimensions. Runtime failures during entity-side validation now settle the operation instead of leaving it busy. Tests cover cancellation between recovery columns, revoked permissions, world unload, growing/invalid dimensions, bounded exhaustion and disabled recovery.
- No production data was changed and no native server was started. See [teleport safety](TELEPORT_SAFETY.md) for configuration, design references, conservative limitations and required live-server scenarios. In particular, collision validation does not lock terrain until the later asynchronous movement.

Final verification: `test verifyObfuscatedJar` **BUILD SUCCESSFUL**; **335 tests: 334 passed, 0 failures/errors, 1 PostgreSQL integration test skipped** (test database not configured). All 231 source/resource/test files matched the build mirror. Packaging checks passed for 182 renamed classes and preserved entry points/resources/notices. Development artifact: `dist/development-20260913/EssentialsDX-0.1.0.jar`, SHA-256 `e5dffb31f4ba63d42dde16e3dddce1ecb609317341e86ccd63b86eaa960a8318`. Matching private mapping and XML results are staged beside it. Earlier checkpoint artifacts remain unchanged.

## September 14 restart repair

Replaced the restart command's chat-only timer and permanently latched failure flag with a dedicated reviewed restart service. Includes off-thread native script preflight, explicit external-supervisor mode, Folia-safe player title/sound scheduling, one formatted title pair per update, stale-update rejection, `/restart cancel`, lifecycle cleanup, permission rechecks during preparation and actionable failure/retry behavior. Scheduler rejection callbacks now release failed preparations/timers; rejected timers do not leak their task counter. Settings, command/permission guides and [restart setup instructions](RESTART.md) are updated.

Native Spigot restart is deliberately not invoked on Folia. Folia requires EXTERNAL mode and an explicitly acknowledged supervisor that relaunches after graceful shutdown. The plugin does not configure hosting panels or start OS processes. No actual host restart, save/relaunch cycle or client rendering has been exercised in this change. Tests use mocked restart/shutdown APIs; passing them does not establish that the user's hosting setup will relaunch Java. The symptom/hosting clarification remains unanswered at this checkpoint.

Final verification: `test verifyObfuscatedJar` **BUILD SUCCESSFUL**; **354 tests: 353 passed, 0 failures/errors, 1 PostgreSQL integration test skipped**. All 233 source/resource/test files matched the build mirror; packaging verified 183 renamed classes and preserved entry points/resources/notices. Artifact: `dist/development-20260914-restartfix/EssentialsDX-0.1.0.jar`, SHA-256 `2e2e75b2f112a9ef18dd1d65cae485206a439d78e506b4942b6630c932f529fc`. Matching mapping and XML results are staged privately beside it. Previous JAR hashes remain unchanged.

## September 15 teleport / RTP checkpoint

- Shared movement cancellation now compares actual positions with configurable tolerances,
  including during RTP preparation and local destination validation. Rotation and small
  boundary-crossing jitter do not cancel; movement beyond tolerance does.
- Added configurable session-only PvP teleport protection and an explicit, default-false
  `essentialsdx.teleport.combat.bypass` permission. Damage attribution, attacker owner
  dispatch, cancellation, deferred rechecks and quit/shutdown cleanup have automated tests.
- RTP world cards start the search directly. Selector-disabled `/rtp` uses the configured
  default. Old two-argument commands ending in `confirm` still work. New-install card lore
  uses small-caps action labels; existing customized lore is preserved.
- RTP rejects impossible border/radius combinations before chunk loading and validates
  actual block-centre distances. Equal minimum/maximum radii are rejected on configuration
  validation. The owner guide explains the inscribed circle and sixteen-block safety margin.
- Invalid movement/combat configuration preserves the working runtime and disk files. The
  complete permission guide now lists 181 declared nodes.

Final verification: `test verifyObfuscatedJar` **BUILD SUCCESSFUL in 4m 12s**; **382 tests:
381 passed, zero failures/errors, one PostgreSQL integration test skipped**. All 239
source/resource/test files matched the build mirror. Packaging verified 187 renamed classes
and retained resources/notices/entry points. Artifact:
`dist/development-20260915-teleport/EssentialsDX-0.1.0.jar`, SHA-256
`4d43b210254dc2458ecb7a2b99e87dc6b14f69ca8181e464eb3763c81470397c`.

No native Paper/Folia server, Minecraft client rendering or sustained multiplayer benchmark
was run for this checkpoint. The full latest prompt and final second audit remain ongoing;
see [the current audit log](NEXT_VERSION_AUDIT.md) for outstanding work, including RTP
fractional-surface discovery, global search admission/timeouts, broader Folia ownership
repairs, announcements and the remaining requested features.
