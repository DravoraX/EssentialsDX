# EssentialsDX changelog

## 0.4.36

- Add the Trade module with a nearby player picker, partial-stack offers, mirrored previews and a confirmation countdown.
- Add Inventory Restore for staff with automatic and manual snapshots, separate inventory and ender chest restoration, and a safety backup before every replacement. Regional workers share history through PostgreSQL.

## 0.4.35

- Show Worth tooltips when EssentialsDX selling, the Economy module or Regional shared sales are disabled. Worth keeps its own enable switch and uses the configured material prices.

## 0.4.34

- Open the configurable player guide with `/help` and the administrative command catalog with `/admin help`. Owners can add instructions for commands from other plugins.
- Show client-side stack worth with PacketEvents. Material prices in the Worth module also apply to `/sell`, `/sell hand`, and `/sellall`.

## 0.4.33

- Simplify the sell menu to a double chest with one confirmation button. Click or shift-click stacks to add them, then close the chest or click the button to sell.

## 0.4.32

- Extend internal bytecode renaming to the Velocity Vanish release jar and obscure eligible string constants in all three release variants.
- Preserve plugin entry points, third-party notices, and the existing GPL-3.0-only terms.

## 0.4.31 — December 21, 2026

- Add opt-in first-join supplies for Regional workers. New shared survival profiles receive 15 steak and five wooden tools through fenced, recoverable inventory delivery, independently of the public kits module.
- Keep existing player profiles ineligible and protect transfers during unfinished native delivery. Upgrade all managed workers before enabling `features.first-join-supplies`.

## 0.4.30 — December 20, 2026

- Refuse Regional startup cleanly when MultiRegionDX has disabled itself, report the dependency failure clearly, and avoid resolving unavailable private API classes during early shutdown.
- Verify both distributions with the full regression, published-server compatibility matrix and a sustained 48-client Regional workload. Native Minecraft 26.2 rendering, RTP and kit claim checks passed on Paper.

## 0.4.29 candidate — December 18, 2026

- Increase the default bounded statistics-menu admission limit from eight to 128 pending viewers per worker. Owners can tune the limit in `modules/stats/config.yml` and safely reload it.
- Share concurrent Balance Top reads and cache the result briefly per worker, so a burst of players opens the same ranking without overwhelming storage. The refresh interval is configurable.
- Add PostgreSQL concurrency, replay and ownership-transfer stress coverage and extend the native Minecraft compatibility matrix.

## 0.4.28 candidate — December 15, 2026

- Added `/leaderboards` and `/leaderboard` with seven configurable boards and both menu styles.
- Regional activity follows fenced PostgreSQL profile checkpoints. Added exact-value SQL indexing for balance ranks.
- Simplified Homes and Kits dialog actions and rebuilt the Stats and Balance Top dialog profiles.

## 0.4.27 preview — December 14, 2026

- Add shared Regional vanish with Network Travel enabled. Hidden staff keep
  their visibility preference through managed handoffs and reconnects.
- Add a Velocity companion that filters tab and player entity packets.
  Hidden handoffs wait for the saved visibility revision to reach every
  configured proxy. Revealing waits for the new revision and refreshes the
  player's native tracker for viewers who missed the initial spawn.
- Verify the exact JARs with 27 focused automated tests and 17 live checks
  on two Folia 1.21.11 workers using the supplied MultiRegionDX API 1.5
  runtime and Velocity JAR. The live test confirmed suppression of actual
  tab and entity packets from a worker that permitted the test viewer to
  see vanished staff.

## 0.4.26 preview — December 14, 2026

- Add opt-in `/vanish` and `/v` on Regional workers in legacy travel mode.
  The current worker hides the staff player's tab entry and entity, checks
  viewer bypass permissions, and blocks managed transfer until vanish is off.
- Both JARs passed packaging checks. The exact Regional preview passed 21
  focused checks on two Folia 1.21.11 workers, alongside 11 automated tests.

## 0.4.25 — December 14, 2026

- Add opt-in Regional kit upgrades priced in XP levels. Tier advancement
  requires the exact saved XP receipt. A reconnect to the origin worker can
  finish a verified upgrade without charging again.
- Hold managed transfers while an XP debit needs reconciliation. Console
  review can close an ambiguous debit with an audit of the reviewed XP cost.
- Preserve existing inventory receipts when upgrading the shared PostgreSQL
  schema. XP upgrades are disabled by default.

## 0.4.24 — December 14, 2026

- Add opt-in Regional kits with the existing browse, preview and confirmation menus.
  Paid claims and money upgrades use shared PostgreSQL balances and kit state.
- Keep overflow private and verify its delivery against a saved inventory receipt.
  Console recovery can quarantine a reviewed ambiguous delivery with a durable audit.
- Enable named spectator cameras for nearby visible players on the same worker.
  Folia requires ownership of both entities by the current tick region.
- Verify the exact release JARs with 1,887 passing automated tests and 196
  checks on two Folia 1.21.11 workers. The native kit checks include recovery
  after a failed SQL finalization and console-only audited quarantine.

## 0.4.23 — December 14, 2026

- Add opt-in Regional `/sell`, `/sell hand` and `/sellall` with the existing
  selection menu, configured prices and shared PostgreSQL economy.
- Bind sales to their origin worker/session and verify the exact receipt in
  saved native inventory before credit. Same-origin reconnect can reconcile
  proved pending sales; unresolved sales block managed travel and capture.
- Add bounded Regional storage inspection and audited, console-only cancellation
  with an exact one-use review. Cancellation never grants credit or returns items.
- Recover an eligible receipt after a rapid reconnect once the preceding session's
  sale operation has finished.
- Keep `features.shared-sales: false` by default. Upgrade every worker sharing
  the database before enabling it. Regional kits, vanish and named spectator
  attachment remain outside this change.
- Verified the exact JARs with 1,858 passing automated tests, one Windows symlink
  skip, 182 live Regional checks and 12 Standalone Folia smoke checks.
  Eight Standalone receipt scenarios passed on Paper and Folia 1.21.11.

## 0.4.22 — December 12, 2026

- Built-in SQL sales verify the exact receipt in saved Minecraft inventory
  before crediting a balance. Reconnect uses the same proof.
- Kit inventory delivery and XP upgrades require the exact saved receipt
  before finalization. If verification fails, the operation stays in review.
- Reconnected players clean up leftover kit receipts for confirmed terminal
  operations while retaining unresolved evidence.
- Verified the exact JARs with 1,834 passing automated tests, 1 skipped
  Windows symlink check, 169 live Regional checks and 12 standalone Folia
  smoke checks. Eight standalone receipt scenarios passed on Paper and Folia.

## 0.4.21 — December 8, 2026

- Added Regional `/spectate off` to exit a native spectator camera in place.
  Named target attachment remains unavailable on managed workers.
- Standalone spectate now verifies mode and camera changes before reporting
  success, and keeps the original mode if another plugin blocks the reset.
- Verified the exact obfuscated JARs with 1,816 passing automated tests,
  1 skipped Windows symlink check, 169 live Regional checks and
  12 Standalone Folia smoke checks. Standalone camera attachment and
  return to Creative passed on Paper and Purpur 1.21.11.

## 0.4.20 — December 8, 2026

- Added Regional `/punish` in inventory and native dialog styles for visible
  players on the current worker.
- Rechecks staff rank and category, preset and action permissions before
  committing. Escalation uses shared PostgreSQL history, and a changed offence
  count invalidates an open review.
- Preserves evidence and action outcomes in the audit. Added clearer loading
  states and accurate feedback for immediate warnings and requested kicks.
- Verified the exact obfuscated JARs with 1,814 passing automated tests,
  1 skipped Windows symlink check, 164 live Regional checks and
  12 Standalone Folia smoke checks.

## 0.4.19 — December 7, 2026

- Added Regional `/sudo` for approved primary EssentialsDX commands and
  lower-ranked players on the current worker.
- Rechecks worker sessions, command permissions and anti-abuse rules before
  dispatch. Server logs record the command label and outcome without arguments.
- Verified the exact obfuscated JARs with 1,800 passing automated tests,
  1 Windows symlink test skipped, 156 live Regional checks and
  12 Standalone Folia smoke checks.

## 0.4.18 — December 6, 2026

- Added Regional `/jail` and `/unjail` with worker-owned enforcement,
  PostgreSQL persistence and an audited release.
- Jail and freeze have independent enforcement and history. The
  `prevent-jailed-teleports` setting controls travel while jailed.
- Verified the exact obfuscated JARs with 1,791 passing automated tests,
  1 Windows symlink test skipped, 152 live Regional checks and
  11 Standalone Folia smoke checks.

## 0.4.17 — December 6, 2026

- Added Regional `/freeze` and `/unfreeze`, with shared PostgreSQL records and
  separate action permissions for issuing and revoking a freeze.
- Enforced freezes on the owning worker while allowing rotation and chat.
  Managed travel checks freezes during countdown and before dispatch.
- Verified the exact obfuscated JARs with 1,781 passing automated tests,
  1 Windows symlink test skipped, 146 live Regional checks and
  9 Standalone Folia smoke checks.

## 0.4.16 — December 5, 2026

- Added opt-in Regional `/banip` and `/unbanip` with PostgreSQL-backed audit,
  keyed address fingerprints, role limits and a console revocation by reference.
- Enforced IP restrictions before fresh login and at the source and destination
  of managed transfers. Existing account bans and maintenance retain their
  separate policies.
- Verified the exact obfuscated JARs with 1,763 passing automated tests,
  1 Windows symlink test skipped, 141 live Regional
  checks and 7 Standalone Folia smoke checks.

## 0.4.15 — December 4, 2026

- Added Regional `/ban`, `/tempban` and `/unban` with shared PostgreSQL
  enforcement, separate action permissions, rank checks and durable audit.
- Fresh logins and source transfer capture check active bans. Console can
  revoke an offline account ban from either worker.
- Added active, expired and revoked account bans to `/history`.
- Verified the exact obfuscated artifacts with 1,747 passing automated
  tests, 1 Windows symlink test skipped, 132 live checks
  across two Folia workers and a Standalone Folia smoke test.

## 0.4.14 — December 4, 2026

- Added Regional `/mute`, `/tempmute` and `/unmute` for visible players on
  the current worker, with separate command and action permissions and
  existing moderation rank, duration and evidence rules.
- Shared active chat restrictions, expiry and revocation audits in PostgreSQL.
  Chat waits for a current policy check after a worker transfer. History now
  shows active, expired and revoked mutes.
- Verified the exact obfuscated artifacts with 1,735 passing automated
  tests, 1 Windows symlink test skipped, 124 native Folia
  network checks and a Standalone Folia smoke test.

## 0.4.13 — December 2, 2026

- Added shared Regional `/maintenance` mode and an audited IGN/UUID allowlist.
  Names can be saved before first login. In-game activation checks the
  operator's access in the same transaction as the mode change.
- New logins use a bounded PostgreSQL check separate from player writes.
  Existing sessions and verified MultiRegionDX handoffs keep moving during
  maintenance.
- Verified the exact obfuscated artifacts with 1,720 passing automated
  tests, 1 Windows symlink test skipped, 116 native Folia
  checks and a Standalone SQLite maintenance smoke test.

## 0.4.12 — December 2, 2026

- Added Regional `/report` and `/cases` (`/reports`) with shared PostgreSQL
  storage, a network-wide report limit and durable audit events.
- Added shared case review, assignment, notes, evidence, appeal references,
  closure and reopening. Case edits check the reviewed revision and the
  staff member's worker session before committing.
- Added private text input and confirmation in native Dialog menus. Inventory
  menus provide a clickable case command. Authorized staff can visit visible
  report subjects in the same worker's managed Overworld.
- Verified the exact obfuscated artifacts with 1,705 passing automated
  tests, 1 Windows symlink test skipped, 108 native Folia
  network checks, and a Standalone Folia smoke test.

## 0.4.11 — November 29, 2026

- Add Regional `/setspawn`, `/setfirstspawn`, and `/firstspawn`.
  Edits use a reviewed location, worker authority, and one durable receipt.
- Use saved regular spawn points from menus, direct commands, managed server
  routes, and spawn-mode hubs. Pending transfers stop if their reviewed point
  changes before admission.
- Verify the exact Regional artifact on two Folia 1.21.11 workers. The live
  run passed 95 checks. The automated suite passed 1,694 checks and
  skipped 1.

## 0.4.10 — November 28, 2026

- Add Regional `/warn`, `/warnings` and `/history`. History uses the existing
  paginated menu and shared PostgreSQL audit records.
- Add reviewed `/clearhistory` with a separate archive permission. The
  operation keeps the original punishment and leaves uncertain outcomes in
  the default history. Command spies redact archive reasons and review tokens.
- Add Regional `/hub` for a configured spawn card or shared warp. Regional
  `/server <alias>` follows the owner's managed destination map.
- Verify the exact Regional artifact on two Folia 1.21.11 workers. The live
  run passed 90 checks. The full automated suite and focused retest passed
  1,683 checks and skipped 1.

## 0.4.9 — November 28, 2026

- Share committed Regional nicknames and name colors across workers using
  fenced PostgreSQL writes. Reuse the standalone formatting and glow commands.
- Add same-worker automatic TPA for the API 1.2 path. Automatic acceptance
  rechecks consent, permissions, privacy and both sessions before teleport.
- Record Regional kicks before dispatch and persist the dispatch outcome.
  Check current authority, the action permission and protected staff rank.
- Add Regional administration aliases and read-only info, module, integration,
  region and RTP doctor commands.
- Verify the exact Regional artifact against two Folia 1.21.11 workers.
  82 live checks passed. The automated suite passed 1,669 checks and skipped 1.

## 0.4.8 — November 28, 2026

- Add Regional player profiles for network playtime, first join and last seen.
  Transfer capture records earned time. PostgreSQL rejects stale owner writes.
- Add worker staff chat, command and social spy, inspection, restart,
  permission inspection, performance diagnostics and configuration previews.
- Add `/back`, `/top` and `/jump` for local travel through MultiRegionDX.
- Recheck live restart authorization before dispatch.
- Verify the exact Regional JAR with 77 checks on two Folia 1.21.11
  workers. In the full automated suite, 1,653 automated tests passed and 1 were skipped.

## 0.4.7 — November 28, 2026

- Add Regional settings, stats, shared PostgreSQL balances and payments, and
  persistent movement speeds. Player writes recheck MultiRegionDX authority.
- Add Regional item tools, workstations, guarded inventory views, native player
  utilities, private messages, player information, announcements and countdowns.
- Verify the exact Regional artifact against two Folia 1.21.11 workers, including
  settings and balances after handoff.

## 0.4.6 — November 27, 2026

- Put the Homes icon search above a scrollable four-column catalog in the
  native dialog. Filter by prefix, clear the filter, or restore the default icon
  from the same screen.

## 0.4.5 — November 26, 2026

- Use neutral small-caps dialog text and colored tooltips. Add independent menu
  style, title, slot label and tooltip overrides.
- Browse all vanilla home icons with page navigation and complete prefix search.
  Chest homes use left-click travel and right-click editing. Dialogs have separate actions.
- Edit kit enablement, icon, display name, access, exact prices, cooldown and
  per-player claim limits. Safe save reviews remain in place.
- Add a persistent standalone `/settings` menu for chat, privacy, notifications,
  visuals, optional natural hostile-spawn control and a supported-platform sidebar.

## 0.4.4 — November 26, 2026

- Add an owner-selected native dialog style with neutral text, item icons,
  simple navigation, and no resource pack. Keep the inventory style as the default.
- Open selling, kit editing, inspection, and workstations directly in their real item slots.
- Add home options for travel, rename, icon selection, and removal. Search the
  vanilla item catalog or choose from the owner's shortcuts. Preserve icons
  across restarts and renames in both builds.
- Add the standalone Stats module and `/stats [username]`. Owners can choose the order,
  appearance and visibility of six metrics. The default shows balance, player
  kills, deaths and playtime.

## 0.4.3 — November 25, 2026

- Release separate standalone and MultiRegionDX regional JARs with version 0.4.3.
- Include configurable player reports and the staff inbox in the standalone build,
  with fixes for stale sell quotes and reload reviews.
- Include shared regional spawn, homes, warps and RTP. API 1.5 network TPA and
  RTP are opt-in and still require acceptance with the matching worker runtime.
- Bind network TPA approval to the exact invitation and preserve regional RTP
  cooldowns and final safety checks.

## 0.4.0-SNAPSHOT — November 2, 2026 (Regional travel preview)

- Add a separate hard-dependent MultiRegionDX worker variant. Standalone keeps its
  full command set; it refuses managed-worker use before opening local repositories.
- Add configurable lime/aqua regional RTP/spawn cards, ownership-checked terrain
  searches on destination workers, a five-second default configurable countdown,
  and same-backend TPA with authoritative region labels and single-use consent.
- Add a bounded player-write/capture FIFO and EssentialsDX-owned shared PostgreSQL
  operation/cooldown/restore records with atomic session/token fencing. Handoff is
  distinct from arrival; ambiguous attempts are retained and never auto-replayed.
- Reject unsupported fractional regional destinations before handoff, keep SDK
  safe-block checks enabled, cancel movement immediately, and snapshot origin
  coordinates without retaining a weak world handle across asynchronous callbacks.
- Reject wither roses in the shared standalone/regional safety validator.
- Keep stateful standalone modules inactive on workers. This is a travel/time
  preview, not a full network port. Cross-backend TPA, general entry routing,
  typed provider adapters, full version/load and rendered/audio acceptance remain
  outside its verified scope. See `docs/MULTIREGION.md` for installation and limits.

## 0.3.5-SNAPSHOT — October 30, 2026 (Standalone time / partial request)

- Add independently permission-gated `/day`, `/night` and `/afternoon`, explicit
  console world selection, other-world permission and validated presets/worlds.
- Use Folia's global scheduler for world time and actor-owned authorization with
  deferred revision/world/expiry checks. No repeating tasks or chunk loads.
- Add the Time module's explained YAML/banner, help, command/permission guides
  and production binding/metadata/pagination regressions.
- Review/checksum the supplied MultiRegionDX private SDK. Regional RTP/spawn/TPA
  integration remains unimplemented pending packaging/coordinated-work direction;
  this release must not be described as managed-worker support.

## 0.3.4-SNAPSHOT — October 19, 2026 (Audit corrections)

- Reconcile existing viewers' vanish bypass grants/revocations on their own
  entity schedulers. Coalesce pending checks, avoid unchanged native updates,
  discard offline cache entries and retain safe module-retirement behavior.
- Make `/spectate off` and the no-argument form safe outside spectator mode.
  Genuine sessions restore the previous mode; disconnected session state expires.
- Resolve `/namecolor` against real named/six-digit hex colours, not arbitrary
  MiniMessage tags. Reject control text; render the existing name as literal text.
- Enforce disabled RGB for legacy repeated-hex and hash input too, including
  the expanded nickname. Named legacy colours still work.
- Suspend retained god protection while Utility is disabled without incorrectly
  requiring recipients to possess a staff command permission.
- Apply curated warp discovery to chat lists and no-argument automatic selection;
  explicitly typed, otherwise permitted unlisted destinations remain usable.
- Enforce Hub WARP's module/command/destination access dependency at admission
  and throughout the countdown, including changed/deleted destinations.
- Fix `/enchant` success and completion linking a newer Spigot snapshot method
  absent from tested older Paper/Folia 1.21.11 builds. Use the stable Keyed API.
- Add negative/positive, deferred-change, lifecycle and bytecode compatibility
  regressions; preserve earlier red evidence and pre-compatibility artifacts.

## 0.3.3-SNAPSHOT — October 19, 2026 (Warp consistency)

- Bulk warp imports now notify open menus once after the entire durable commit.
  Failed, no-op and home-only imports do not trigger a warp refresh. Successful
  internal location loads also notify on data/order changes, outside the lock.
- Regular `/warp` completion filters disabled, permission-locked and unlisted
  destinations using one configuration snapshot and current sender permissions.
  Staff `/delwarp` retains all saved names; extra arguments return no suggestions.
- Remove a per-name regular-expression allocation from curated warp discovery.
- Add import failure/retry/observer/order and production-wired completion tests.

## 0.3.2-SNAPSHOT — October 16, 2026 (Owner workflows)

- Player configuration reloads now use a validated, backed-up green/red review
  GUI with file-specific errors and retry. Console retains text confirmation.
- Setup module pages expose Review & Save directly, distinguish live state from
  draft selection, and show a saved result. Explain missing Discord prerequisites.
- Maintenance accepts persistent, audited case-insensitive IGNs before first join;
  UUID entries remain optional and IP bans still take precedence.
- Open warp menus refresh after committed location changes and configuration
  publication. Add per-destination artwork, lore, ordering/access gates, helpful
  empty states, live pagination and a manual refresh control.
- Correct command-disabled diagnostics, refresh Bukkit's cached permission-denial
  text on reload, and read module/command gates from one configuration snapshot.
- Add owner-workflow regression tests and a dedicated upgrade/configuration guide.

## 0.3.1-SNAPSHOT — October 16, 2026 (Audit fixes + kits)

- Guard native `/invsee` and other-player ender-chest views after opening: current
  base/`.others` permissions, module/command switches and target validity are
  rechecked on transfers and an idle sweep. Revoked views close; Folia's deliberate
  cross-player native-inventory restriction remains.
- Reauthorize queued `/give` and `/whois`, including private snapshot delivery.
- Suppress vanished reconnect announcements; safely retire disabled Vanish
  sessions on player/viewer owners. Protection remains until successful reveals;
  rejected reveals retry and stale callbacks respect reactivation.
- Preserve owner-removed nested help entries and grouped announcements across
  configuration saves, restart and appearance-preset application.
- Paginate compact admin menus so all 27 modules remain accessible.
- Honor disabled nickname restoration and native player visibility in `/list`.
- Bind kit menu actions/copy editing to their opener; validate starter materials,
  counts, metadata size, canonical tier/slot keys and custom setting types.
- Reject kit cooldown/XP values that silently default, truncate or wrap.
- Resolve queued kit rewards' `%player%` from the account's current name at
  dispatch, not its old purchase-time name; retain UUID/tier/operation binding.
- See [exact-artifact verification](docs/DEVELOPMENT_VERIFICATION_2026-10-16_AUDIT_FIXES.md)
  for regression evidence, upgrade cautions and remaining limits.

## 0.3.0-SNAPSHOT — October 16, 2026 (Lime + Aqua)

- Refreshed all menu families, six workstation titles and authored message
  defaults: lime actions, aqua navigation, baby-blue headings, readable dark
  window titles, small caps, whitespace and clearer first-time-player guidance.
- Added spaced warp/TPA cards, friendly empty/locked states, cyan home beds,
  explicit red home deletion confirmation, kit preview-first navigation and
  configurable claim controls. Existing inventory/access protections remain.
- Added an explicit reviewed visual preset under `/edx setup` → Appearance.
  Access/gameplay/data are preserved, including owner-removed categories.
- Passed 1,288 tests, 204 selected native menu views across all four 1.21.11
  platforms and 24 SQLite integrity/FK checks. Test-worker lifetime is bounded.
  Final JAR/API/obfuscation checks passed; rendered-client/audio QA remains open.
  See [exact evidence and retained preliminary failures](docs/DEVELOPMENT_VERIFICATION_2026-10-16_VISUAL_REVAMP.md).

## 0.2.16-SNAPSHOT — October 16, 2026 (travel-selector reliability)

- Bound shared warp/RTP/TPA views to their opener and settings revision, restricted
  selection to ordinary left/right clicks and admitted at most one queued action
  per view. Stale, foreign, cancelled, shortcut and duplicate actions are refused.
  Access/revision is rechecked after the close event too; no global session map or
  repeating menu task was introduced.
- Warp cards retain immutable entries and a live permission/module/command/
  revision/destination guard during warm-up. `/tpahere` now passes its real
  direction and configurable `player-here-lore` across pages; `[]` and old-file
  fallback work. Expired displayed snapshots show zero, not one second.
- Added 23 selector and four command-to-selector tests; 73 focused and 1,277 full
  tests passed with zero failures/errors/skips, including actual PostgreSQL.
  Obfuscated final-JAR/API checks passed, with 261 implementation classes renamed.
- All four 1.21.11 platforms passed scoped native menu packets, access/reload
  rejection, rapid request/accept/deny and cancelled warm-ups, plus economy/home/
  six-workstation regressions and clean shutdown. Independent state and 24/24
  SQLite integrity/foreign-key checks passed. The retained Folia retry corrected
  a small-caps assertion in the harness, not the frozen production JAR.
- No command, permission or schema migration; existing shared TPA authority and
  the old selector overload remain. Full feature/version/load and rendered-client
  acceptance is still open. See [exact verification](docs/DEVELOPMENT_VERIFICATION_2026-10-16_TRAVEL_MENUS.md).

## 0.2.15-SNAPSHOT — October 16, 2026 (nickname privacy and command coverage)

- Fixed `/realname` matching of colored multiword nicknames and replaced remote
  mutable display-name reads with committed cached EssentialsDX profiles. Canonical
  vanish and native visibility hide private identities; authorized staff/self and
  console behavior are covered. Other plugins' display-only names are not an
  EssentialsDX nickname registry. No extra region fan-out or database reads.
- `/inspect` now samples actual modified maximum health on the target owner,
  rather than assuming 20. No new permission, command or storage migration.
- Added 466 actual-installation routing/gate tests for all 117 canonical commands
  and 17 aliases, compared with a separately reviewed binding contract. The
  [versioned inventory](docs/COMMAND_COVERAGE_0_2_15.md) records implementation
  references and 14 GUI families; handler test doubles do not certify full feature
  success. Main and supplemental registrations share the tested installer.
- Full suite: 1,250 tests, zero failures/errors/skips including actual PostgreSQL;
  261 classes renamed and independent final-JAR API compilation passed.
- The frozen JAR passed nickname/privacy/modified-health deltas, 536 unprivileged
  namespaced command/alias denials and economy/home/six-workstation regressions on
  all four 1.21.11 platforms. Temporary helpers/grants were removed and independent
  saved-profile/native-inventory/economy checks passed. No new forced-crash run is
  claimed. See [exact verification](docs/DEVELOPMENT_VERIFICATION_2026-10-16_COMMAND_COVERAGE.md).
- Full feature/GUI, requested version-matrix and sustained-workload acceptance
  remain open. Completed 0.2.14 recovery evidence stays closed in its original scope.

## 0.2.14-SNAPSHOT — October 15, 2026 (deferred staff-action fixes)

- Verification follow-up on the unchanged JAR: 36 native recovery scenarios passed
  across Folia/Paper/Spigot/Purpur 1.21.11, closing the finite named recovery matrix.
  Missing/mismatched/ineligible receipts stay uncredited, real pre-removal
  disconnect retains items and permits one fresh retry, and failed recovery
  survives a verified process stop/restart with one credit. Independent saved
  SQL/NBT checks passed; fixture baselines restored and helpers removed recoverably.
  Nine new automated tests bring the full suite to 772, zero failures/errors/skips,
  including actual PostgreSQL. No production code, schema, permission or version
  change was needed. See [recovery verification](docs/DEVELOPMENT_VERIFICATION_2026-10-15_RECOVERY_MATRIX.md).
- Fixed queued glow/sudo/inspect authorization and response ownership. Permission
  providers run on the actor owner, mutations/snapshots on the target owner, and
  replies return to the actor. Configuration changes/expired authorization refuse
  stale tasks; private inspection rechecks access before data delivery.
- Preserved existing permission semantics, including glow `.others` and sudo/
  inspect base-target authority. Explicit self glow no longer incorrectly needs
  `.others`; downstream sudo failure no longer claims success or blindly retries.
- 763 full tests passed, zero failures/errors/skips including actual PostgreSQL;
  261 classes renamed and independent final-JAR API compilation passed.
- Real non-OP LuckPerms/Folia passed 16 queued revocations, contextual grants,
  speed-I/O revocation and allowed cross-region glow/sudo/inspect. Three earlier
  attempts stopped on fixture regeneration assumptions; their cleanup/evidence
  remains retained. The final run used Normal difficulty and restored the original.
- Replaced the mixed release backlog with four finite local workstreams, separate
  host/client checks and optional integrations. External balance providers do not
  block the user's built-in-only scope; the old checklist is preserved as history.
  See [exact verification](docs/DEVELOPMENT_VERIFICATION_2026-10-15_STAFF_ACTIONS.md).

## 0.2.13-SNAPSHOT — October 15, 2026 (storage admission checkpoint)

- Native-only follow-up on the unchanged JAR: all four 1.21.11 fixtures passed
  actual home/profile replacement failures, refused publication, fresh reviewed
  retry, force-stop after acknowledged saves, two-login GUI/nickname recovery and
  cleanup. Fixed stale recovery-guide wording about legacy APIs; no rebuild or
  production version/schema change. See [scope](docs/DEVELOPMENT_VERIFICATION_2026-10-15_FILE_DURABILITY.md).
- Bounded `/edx storage` workers: one action per operator and 16 per server,
  immediate busy rejection without more queued workers, safe release after
  completion/failure/scheduling rejection and identity-safe late cleanup.
- Made recovery-review capacity admission atomic and added the storage-worker
  counter to `/edx debug`. Updated storage configuration/recovery/permission guides;
  no new permission, command, schema or public API is required.
- 744 automated tests passed, zero failures/errors/skips, including actual
  PostgreSQL. Obfuscated final-JAR/API checks passed, 261 classes renamed.
- Real non-OP LuckPerms on Folia passed cancellation denial, revocation during
  blocked SQL, six duplicate rejections, admission cleanup, fresh-review enforcement
  and one durable cancellation audit with no money/native-inventory change.
  A first run hit vanilla command-spam protection; evidence is retained and test
  pacing fixed without weakening server limits.
- All four 1.21.11 fixtures passed economy/home/six-workstation regressions, clean
  shutdown and 24/24 SQLite integrity/foreign-key checks, with no pending sales or
  temporary failure triggers. See [exact scope and limits](docs/DEVELOPMENT_VERIFICATION_2026-10-15_STORAGE_ADMISSION.md).

## 0.2.12-SNAPSHOT — October 15, 2026 (sale recovery checkpoint)

- Added `/edx storage cancel <UUID> [confirm]` for unstarted PREPARED reservations,
  with a separate action permission, exact action-bound review, row-locked state
  check and atomic staff audit. No money/items are granted, removed or returned.
  Later states, contradictory transactions and a live debit race fail safely.
- Permission guide now covers all 201 declared nodes. The trusted admin wildcard
  includes the new action; base storage permission alone does not. Bundled storage
  commentary explains the workflow and warns against deleting recovery records.
- 736 automated tests passed with zero failures/errors/skips, including actual
  PostgreSQL. Final obfuscated JAR/API verification passed, 259 classes renamed.
- Final-JAR Paper/Folia each passed full/custom-inventory process interruption
  after intent-write failure and after saved-inventory credit failure, reconnect
  twice without replay, reviewed cancellation/audit and successful later sale.
- All four 1.21.11 fixtures passed native economy/home/six-station regressions,
  stopped cleanly and passed 24/24 SQLite integrity/foreign-key checks with no
  pending sales or temporary failure triggers. This is scoped acceptance; see
  [verification and open limits](docs/DEVELOPMENT_VERIFICATION_2026-10-15_BOUNDARIES.md).

## 0.2.11-SNAPSHOT — October 15, 2026 (reliability checkpoint)

- Fixed cold pre-generated Spigot chunk loading: a lazy chunk handle was not a
  disk load. The bounded fallback now loads without generation, hands retention
  to its owned ticket and releases only its own generic cold-load request.
- Made built-in sale pending-check/reservation one cross-server transaction using
  an additive per-owner admission row. Shared SQL nodes must upgrade together.
  Legacy unresolved records remain recoverable; no balance reset is introduced.
- 723 tests passed with zero failures/errors/skips, including actual PostgreSQL
  concurrency. A real PostgreSQL backup restored into a separate database and
  exact accounts/transaction/sale payload comparisons passed.
- Final-JAR Paper/Folia full/custom-inventory force-stop/restart proved one
  native receipt/SQL boundary without duplicate credits or item return. Spigot
  passed cold generated RTP in all three dimensions twice, including five titles.
- All four 1.21.11 fixtures passed scoped economy/home/workstation regressions;
  a ten-minute Folia workload acknowledged all 1,192 commands on both workers.
  All stopped cleanly and 24/24 SQLite integrity/foreign-key checks passed.
- 259 implementation classes renamed; independent final-JAR API compilation
  passed. Full version/feature, every crash boundary, host relaunch, real-client
  visuals/audio and long-duration/capacity gates remain open. See the
  [dated verification](docs/DEVELOPMENT_VERIFICATION_2026-10-15_RELIABILITY.md).

## 0.2.10-SNAPSHOT — October 14, 2026 (acceptance checkpoint)

- Corrected sell-menu shortcut guidance/configuration commentary: normal clicks
  select previews, not deposits or dragging. Update customized messages manually.
- Added repeatable native tooling for real contextual LuckPerms/queued utility
  revocation, full-inventory/custom-item/disconnect/stale/rapid sales, and all
  default command/alias denials. Test-only addons are never distributed.
- Final-JAR Folia/Purpur sale edge cases and all 268 default-denial requests each
  passed; Folia passed real cross-region LuckPerms checks and speed-I/O revocation.
  Purpur passed native feature/economy/workstation/home/admin/RTP regressions.
- A five-minute Folia workload passed 596 commands across separated regions;
  partial-window whole-JVM JFR observations are retained, not leak/capacity claims.
- October 9 build: 714 tests passed, one optional PostgreSQL skip; 259 implementation
  classes renamed and independent API compilation passed. No Java class changed
  from 0.2.9; old exact-artifact evidence stays separate. See the
  [dated report](docs/DEVELOPMENT_VERIFICATION_2026-10-14_GATES.md)
  and [open release gates](docs/RELEASE_GATES.md); this is not full certification.

## 0.2.9-SNAPSHOT — October 9, 2026 (reliability checkpoint)

- Added independently configurable maintenance/IP-ban modules with durable local
  SQLite audits, UUID allowlists, expiry and private server-specific address HMACs.
- Added owner-allowlisted kit command rewards, permission rechecks, bounded queues,
  ordered reservations and uncertain-result review instead of blind command replay.
- Built-in sales persist a native inventory receipt for positive-proof reconnect
  reconciliation. The sell GUI selects stacks without taking temporary deposits.
- Profile mutations stage/save before cache publication; migration/legacy location
  primitives are durable and worker-only. New asynchronous home/warp API methods
  replace unsupported synchronous Player setters; consumers must update.
- Spigot RTP defaults to a generated-neighborhood preflight, avoiding intentional
  fresh generation. Pregeneration is required; this does not supply an async API.
- 714 automated tests passed, one optional PostgreSQL skip; 259 implementation
  classes renamed and independent API compilation passed. Exact-JAR Paper/Folia
  login, rewards, home/profile, sale/payment, RTP/countdown and interrupted sale
  receipt/restart checks passed. Spigot guarded refusal/pre-generated Overworld
  travel and Purpur startup/diagnostics passed. See the [dated verification](docs/DEVELOPMENT_VERIFICATION_2026-10-09_RELIABILITY.md);
  broader release gates remain open, without universal certification.

## 0.2.8-SNAPSHOT — October 5, 2026 (development checkpoint)

- Added the configurable `/cases` staff GUI: spacious case cards, Open/Closed/All
  filters, complete paged evidence/appeal/audit readers and UTC identity details.
- Claim-self, note, evidence, appeal, close and reopen actions require a final
  confirmation. Exact case revisions reject concurrent/replayed reviews without
  overwriting data or appending an extra audit. Explicit chat/console commands remain.
- SQL pages are bounded to twenty cards, with full totals and an ordered All-case
  index. Async input uses reference identity; player/permission operations stay on
  the owner. Menu layout snapshots survive reloads during pending reads.
- Added the explained/bannered `modules/moderation/case-menu.yml`, help guidance,
  permission notes and case-desk runbook. Corrected gradient titles caught in native testing.
- 682 automated tests passed, one optional PostgreSQL skip; 245 implementation
  classes renamed and exact-JAR API consumer compilation passed. Paper/Folia
  1.21.11 case/edit/stale-review/audit/full-restart and built-in sale/payment
  regressions passed. Broader release gates remain open; see the dated report.

## 0.2.7-SNAPSHOT — October 5, 2026 (development checkpoint)

- Added independent `/walkspeed` and `/flyspeed` commands with separate `.others`
  permissions, configurable caps, reset and permission-checked join restoration.
  `/speed` keeps automatic mode selection and now persists its selected mode.
- Preferences commit one local SQLite row off-thread before runtime application
  or success feedback. One admitted writer, cache-only join reads, exclusive
  ownership and fail-closed startup avoid unbounded work or empty recovery resets.
- Added the explained/bannered `modules/utility/speeds.yml`, permission-inspector
  guidance, help tiles and save/queue/failure diagnostics.
- 652 automated tests passed, one optional PostgreSQL skip; 239 implementation
  classes renamed and an independent API consumer compiled. Exact final JAR
  passed speed write/permission/reconnect and full restart/reset tests on
  Folia/Paper/Purpur/Spigot 1.21.11. Paper/Folia built-in sale/payment regressions
  and acknowledged-operation forced-process-crash/restart checks passed without
  item return or transaction replay. Intermediate inventory/SQL boundaries and
  broader release gates remain open; see the dated verification report.

## 0.2.6-SNAPSHOT — October 5, 2026 (development checkpoint)

- Pending-sale administration now shows the full backlog across pages rather
  than silently limiting visibility to the first 100 records. Startup reports
  the full pending count.
- Confirmed staff recovery records the actor and outcome in a durable SQL audit
  in the same transaction as an applied/rejected credit and sale state. Repeat
  confirmations cannot pay twice. The audit table migrates existing 0.2.x SQL
  databases additively.
- Added `/edx storage audit <UUID>` and clearer manual-review messaging for
  ambiguous inventory states and rejected credits.
- 626 automated tests passed, one optional PostgreSQL skip; 237 implementation
  classes renamed and an independent API consumer compiled. Exact final JAR
  passed Paper/Folia 1.21.11 synthetic recovery, rejection, paging and audit checks.
- The Minecraft inventory save and SQL commit remain separate; this does not
  certify automatic reconciliation after a native crash or external provider
  interruption.

## 0.2.5-SNAPSHOT — October 5, 2026 (development checkpoint)

- Active sessions now receive configurable periodic profile checkpoints, including
  playtime and last-seen. Failed or rejected profile saves are retried on later
  ticks without player activity; work remains coalesced and off-thread.
- Fixed duplicate joins resetting the uncheckpointed session clock.
- Snapshot copies each profile/session pair under a short lock so the worker
  does not hold the mutation lock while traversing a large cache.
- Added bounds, retry, shutdown, double-counting and abrupt-JVM-exit tests.
- 621 tests passed, one optional PostgreSQL skip; verified obfuscation and API
  compatibility. Exact final JAR passed native Paper/Folia 1.21.11 online
  checkpoint tests with healthy diagnostics and clean shutdown. Other release
  gates remain open.

## 0.2.4-SNAPSHOT — October 3, 2026 (development checkpoint)

- Reject invalid replacement YAML before changing current/backup snapshots.
- Require atomic replacement instead of silently using a non-atomic fallback.
- Refuse empty profile/location/legacy economy initialization when the primary is
  missing but its recovery backup remains; protect empty-database economy imports.
- Validate diagnostic metric names before writes, not after a successful mutation.
- Added injected replacement/backup-failure and explicit recovery regressions.
- 611 tests passed, one optional PostgreSQL skip; verified 233 renamed classes
  and independent API consumer compilation. Exact artifact passed focused native
  Paper/Folia 1.21.11 homes, destinations and sale/payment regressions; stopped
  SQL/native inventory checks passed. Broader release gates remain open.

## 0.2.3-SNAPSHOT — October 2, 2026 (development checkpoint)

- Built-in SQL sale credit, transaction record and final sale status now commit
  together, including administrator-confirmed recovery. Rejected credits retain
  their durable decision and enter REVIEW in the same transaction.
- Completion uses the saved player identity/amount without live player-name reads
  on the database worker. Older matching interrupted credits replay without
  another balance change; ambiguous inventory states remain manual-review only.
- Added concurrent recovery, rollback, disconnect-after-checkpoint and child-JVM
  abrupt-exit tests. Full suite: 601 passed, one optional PostgreSQL skip.
- Exact obfuscated JAR passed Paper/Folia 1.21.11 sales/payments, classic Vault
  consumer and synthetic reviewed-recovery command checks, plus stopped SQL/native
  inventory consistency checks. Broader crash/provider gates remain; 0.2.2 is unchanged.

## 0.2.2-SNAPSHOT — October 1, 2026 (development checkpoint)

- Added reviewed, rank-protected inactive-history archiving with separate explicit
  permissions. Append-only archive metadata preserves actor, reason, date and
  operation ID; enforcement and escalation still use the complete history.
- `/history <player> all` exposes archived records and their audit metadata to
  authorized reviewers. Confirmation expires, is one-use and rejects stale history.
- Fixed review selection across expiry: newly expired punishments cannot silently
  enter the previously reviewed archive operation.
- Full suite: 584 passed, one optional PostgreSQL skip. Verified obfuscation with
  233 renamed classes and independent public-API consumer compilation.
- Exact artifact passed Paper/Folia 1.21.11 archive, home/destination, workstation,
  admin, all-three-world RTP and sale/payment checks. Original Vault on Paper and
  VaultUnlocked on Paper/Folia passed classic API checks with the built-in provider.
- Broader version/integration/crash/load/visual acceptance remains open; see the
  detailed verification record and release-gate checklist. Older JARs are unchanged.

## 0.2.1-SNAPSHOT — September 30, 2026

- Warp creation/deletion and both spawn-setting commands save before confirming.
  Shared bounded storage admission, stale-delete checks and owner-thread replies
  preserve the existing schema and legacy synchronous public APIs.
- Added destination disk-failure, rejection, contention, reader availability,
  acknowledgement ordering and abrupt child-JVM-exit coverage.
- Fixed Gradle resource caching after version changes; obfuscated-artifact
  verification now rejects mismatched packaged `plugin.yml` versions.
- Added disposable native destination and independent Vault-consumer probes.
- Full suite 567 passed/one optional PostgreSQL skip; exact obfuscated artifact
  passed Paper/Folia destination, home, RTP, menu and economy flows. Real Vault and
  VaultUnlocked bridge checks passed within the documented classic API scope.

## 0.2.0-SNAPSHOT — September 29, 2026

- Started a new development version; generated `plugin.yml` now reports
  `0.2.0-SNAPSHOT`, not the previous `0.1.0-SNAPSHOT`.
- Home commands and reviewed GUI changes save before publishing/confirming.
  Added bounded admission, off-thread persistence and entity-thread completion.
- Added storage failure, shutdown, stale review, acknowledgement ordering and
  abrupt child-JVM exit tests, plus a native home GUI/disk-verification harness.
- Preserved the existing location schema, public API and earlier build artifacts.
- Documented remaining write-behind APIs/profile paths and release limitations.

See the [exact build evidence](docs/DEVELOPMENT_VERIFICATION_2026-09-29_HOMES.md).
`SNAPSHOT` denotes a development build. Feature completion and certification are
tracked separately in [release gates](docs/RELEASE_GATES.md).

## Previous 0.1.0-SNAPSHOT development artifacts

Earlier increments shared a version and are distinguished by their dated artifact
directories and SHA-256 hashes. They must not be treated as identical JARs. The
last such increment is recorded in the [moderation outbox verification](docs/DEVELOPMENT_VERIFICATION_2026-09-28_OUTBOX.md).
