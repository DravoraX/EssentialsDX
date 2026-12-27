# EssentialsDX — full 54-section requirements audit
Date: 15 September 2026

Follow-up: [September 16 implementation and verification](DEVELOPMENT_VERIFICATION_2026-09-16.md)
records the economy/presentation increment and native tests of its exact obfuscated JAR.
This audit is retained as the historical baseline; the follow-up does not close every finding.

Earlier follow-up: [September 21 RTP/reliability verification](DEVELOPMENT_VERIFICATION_2026-09-21.md)
records the reproduced Folia RTP fix, common countdowns, permission dispatch, admin-menu
recovery and actual supervised restart test.

Earlier follow-up: [September 23 durability/cases verification](DEVELOPMENT_VERIFICATION_2026-09-23.md)
records commit-before-acknowledgement local moderation, crash tests, active-mute restart
enforcement on Paper/Folia, audited cases, permission/RTP diagnostics and the legacy
economy SQLite migration. This addresses F4's former queued-YAML acknowledgement gap;
it does not certify external-provider atomicity or complete F5's multi-file recovery.
Earlier follow-up: [September 24 recovery verification](DEVELOPMENT_VERIFICATION_2026-09-24.md)
adds crash recovery for plugin-owned configuration groups and setup spawns, with
real subprocess crash tests and native startup recovery. It does not make all
profile/home/inventory writes one transaction. Native Spigot RTP exposed a client
timeout during synchronous generation and remains a release gate.
Earlier follow-up: [September 28 TPA verification](DEVELOPMENT_VERIFICATION_2026-09-28.md)
records session-only automatic TPA consent, full automated tests and native Paper/Folia
acceptance. The bounded Spigot queue did not close the fresh-generation timeout gate.
Latest follow-up: [September 28–29 outbox verification](DEVELOPMENT_VERIFICATION_2026-09-28_OUTBOX.md)
adds transactionally recorded moderation notifications, bounded restartable retries
and explicit privacy/duplicate-delivery boundaries. Real Discord integration and
the rest of the [release gates](RELEASE_GATES.md) remain separate acceptance work.
The latest report's remaining-boundaries section is the current delta. Original findings
and line references below retain their September 15 context, not current code locations.

## Verdict

**No: the complete attached prompt has not been implemented or fulfilled.** Several substantial
systems are absent, several implementations only partially match the requested behavior, and
the exact latest JAR has not completed the requested native Paper/Folia, visual, crash and
load acceptance tests. It is a development build, not an accepted production release.

I read the attachment in full: **2,077 lines, 54 numbered sections, plus the final instruction**.
Its SHA-256 is `8f356d341bf8d8665bb89e3739a6baaf4bc0f401be4c6233594c0e500fa9994a`.
It is byte-for-byte identical to the previous attachment under `e53323a9-…`; this is not a
different specification or a newly expanded scope.

The previous development checkpoints did real work, but they did not complete this specification.
The older September 8 report's 8.5/10 assessment is not an appropriate acceptance rating for
this much larger, still-incomplete 54-section request.

## Scope and evidence

This is a **complete requirements-compliance matrix**, accompanied by targeted code findings,
whole-source searches, build/test/coverage inspection, dependency inventory and a runtime
dependency advisory check. It does **not** claim a fresh line-by-line security review of every
statement, a formal proof of correctness, or completion of the requested post-implementation
second audit. No plugin source, configuration defaults, production data or JAR was changed
during this review. The report is the only project deliverable from this audit.

Reviewed baseline:

- 120 production Java files, 51 resource files and 68 test files: **239 files**.
- All 239 matched the isolated build mirror by SHA-256 during this review.
- 106 canonical command declarations and 181 declared permission nodes.
- 50 configuration-managed YAML resources; the additional resource is the plugin descriptor.
- Latest artifact: [September 15 development JAR](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/dist/development-20260915-teleport/EssentialsDX-0.1.0.jar).
- JAR SHA-256: `4d43b210254dc2458ecb7a2b99e87dc6b14f69ca8181e464eb3763c81470397c`.
- Existing matching September 15 build: `test verifyObfuscatedJar`, successful in 4m 12s.
  **382 tests: 381 passed, 0 failed, 0 errors, 1 PostgreSQL integration test skipped.**
- Packaging verification: 187 renamed classes, retained public entry points/resources/notices,
  no Java sources or private mapping packaged inside the JAR.
- Tests were not rerun in this audit: their existing results were checked against the unchanged
  source mirror. The dependency report was run afresh and completed successfully.
- Historical documents record earlier native tests. They do not validate changes in this exact
  artifact. The previous local native-test fixture directory is currently absent; no server
  or Minecraft client was launched during this audit.

### What the passing tests actually cover

JaCoCo reports for the matching build:

| Measure | Result |
|---|---:|
| Executable line coverage | 45.8% — 4,757 covered / 10,393 total |
| Branch coverage | 39.6% — 2,577 covered / 6,510 total |
| Method coverage | 44.6% |
| Command package line coverage | 16.1% |
| Menu package line coverage | 19.9% |
| Announcement package line coverage | 0.0% |
| Platform scheduler package line coverage | 48.9% |
| Moderation package line coverage | 57.8% |
| Kit service/model package line coverage | 66.9% |
| Kit storage package line coverage | 97.8% |
| Storage package line coverage | 78.8% |
| RTP package line coverage | 85.7% |
| Teleport package line coverage | 88.2% |
| Configuration package line coverage | 88.2% |

Coverage describes execution by the automated suite, not correctness, native server behavior
or visual quality. A high ledger score does not mean all kit GUI paths were exercised. Conversely,
uncovered code is not automatically broken.

Evidence: [matching XML test results](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/dist/development-20260915-teleport/private/test-results),
[JaCoCo report](C:/Users/ZenBook/.codex/tmp/edx-next-build-20260911/build/reports/jacoco/test/html/index.html),
[coverage XML](C:/Users/ZenBook/.codex/tmp/edx-next-build-20260911/build/reports/jacoco/test/jacocoTestReport.xml).

## Requirement-by-requirement result

Status definitions:

- **Core implemented:** the main requested behavior exists with targeted automated evidence;
  it still needs the applicable live acceptance checks.
- **Partial:** useful code exists, but there are known functional, configuration or workflow gaps.
- **Missing:** the requested feature or workflow is not implemented.
- **Unverified / unmet:** the required validation or completion condition has not been achieved.

These sections overlap, so their counts must not be presented as a percentage of completed work.

### Sections 1–18

| # | Requirement | Status | What exists / what is still missing |
|---:|---|---|---|
| 1 | Complete existing-project audit first | Partial | Substantial audits and targeted repairs exist. There is no completed latest-prompt first-audit record covering every file/path before its changes; work began while findings and coverage remained open. |
| 2 | Full Paper/Folia compatibility | Partial | Entity/region/global/async scheduler abstraction exists. Ownership assumptions remain in broadcasts, moderation and cross-player authorization. Some Folia features are deliberately unavailable. Exact-build acceptance is missing. |
| 3 | One global cooldown/countdown framework | Partial | TeleportCoordinator centralizes teleport warm-ups; CooldownService handles reusable deadlines. There is no complete per-action framework exposing all requested cooldowns, title/subtitle/action-bar styles and policies. |
| 4 | Safe, non-instant home teleportation | Core implemented | Normal default delay is three seconds; OP has a delay bypass by default. Collision/footprint validation and bounded home recovery exist. Native terrain/region reliability is not fully certified. |
| 5 | TPA/TPAHere countdowns and presentation | Partial | Both accepted travel directions use the shared coordinator. Full configurable title/subtitle/action-bar countdown presentation and per-action timings are missing. |
| 6 | Reliable movement cancellation | Core implemented | Position tolerance, rotation exclusion, world checks, countdown/validation/RTP-preparation cancellation and regression tests are present. Native event ordering still needs validation. |
| 7 | Combat prevents protected teleports | Partial | PvP tags, cancellation, protected-reason configuration, default-false bypass and deferred travel checks exist. Request creation is not integrated with a complete TPA combat/ignore/preference policy. Tags intentionally clear on quit. |
| 8 | /tpaauto | Missing | No registered command, persistent preference, auto-accept or related integration. |
| 9 | Complete reliable RTP rework | Partial | Bounded attempts, async loading where supported, ownership/safety checks, radius fixes and sliced scanning exist. Fractional landing-height discovery, global admission limits, stalled-search deadlines and full terrain/multiplayer testing remain. |
| 10 | Redesigned direct-selection RTP GUI | Partial | World-card clicks start searching directly. Configurable slots/materials/text exist. No live remaining-cooldown display; world cards do not use the shared custom-texture renderer; complete visual acceptance is absent. |
| 11 | Economy k/m/b/t parsing | Missing | The parser uses BigDecimal directly. Values such as 20k, 1m, 1b and 1t are rejected. Decimal/exponent safety is implemented, but abbreviations are not. |
| 12 | Configurable paginated Baltop GUI | Missing | /baltop renders chat lines. No leaderboard inventory GUI with heads/pagination exists. |
| 13 | Independent announcement timing and polished defaults | Partial | Multiline chat, titles, action bars, sounds, permissions and groups exist. All groups share one timer. Independent intervals and the complete store/vote default examples are absent. |
| 14 | /announcement text [subtext] | Missing | No dedicated registered command/handler. Automatic announcements do not satisfy this requirement. |
| 15 | Complete kits rework | Partial | Durable claims, permissions, cooldowns, serialized items, equipment capture, previews, editor and overflow exist. Direct creation workflow, command rewards, full editor controls and complete acceptance remain unfinished. |
| 16 | /kit create actually creates without unexpected GUI | Partial | It captures inventory/armor/offhand and protects duplicate names, but calls saveReview and requires another GUI confirmation before saving. This conflicts with the specified direct-create behavior. |
| 17 | Complete professional kit editor | Partial | Copy-canvas editing, capture, price/cooldown controls, save/cancel and click guards exist. Permission/icon editing still redirects owners to YAML; commands/rewards are not implemented; layout and several labels are hardcoded. |
| 18 | Simple, centered /kits browser | Core implemented | /kits opens directly; small collections center; layouts/icons/lore/navigation are configurable; progression is hidden by default without deleting old data. Exact client rendering and full interaction acceptance remain. |

### Sections 19–36

| # | Requirement | Status | What exists / what is still missing |
|---:|---|---|---|
| 19 | /walkspeed with persistence and limits | Missing | Only /speed exists; there is no dedicated command or persistent walk-speed profile. |
| 20 | /flyspeed with persistence and limits | Missing | No dedicated command or persistent fly-speed profile. |
| 21 | /clearhistory with synchronized deletion | Missing | History viewing and audited revocation exist; there is no safe configurable history-clear command/workflow. |
| 22 | IP banning | Missing | Punishment records may contain an IP hash, but login enforcement checks player UUID bans, not an IP-ban index. Hashing an IP is not IP banning. |
| 23 | Private evidence conversation | Partial | Evidence fields, minimum-length requirements and --evidence arguments exist. No private chat capture with cancellation/timeout, configured format/link validation or the requested conversation flow. |
| 24 | Punishment/evidence Discord webhooks | Missing | The optional Discord bridge relays chat/join/quit events. It is not connected to punishment records or evidence and does not implement the requested punishment embeds. |
| 25 | /countdown with configurable audience and display | Missing | Restart and teleport timers exist, but not this independent command. |
| 26 | Complete overhaul of every GUI | Partial | Homes, kits and history have useful layout improvements. Other menus remain dense or inconsistent. Not every screen/button/state has been reviewed in a rendered Minecraft client. |
| 27 | Global GUI design system everywhere | Partial | Shared text palette, small-caps handling, menu items, slots and transitions exist. Adoption is inconsistent; some screens hardcode materials, positions, copy and styling. |
| 28 | Appropriate custom head textures | Partial | A validated Mojang texture-hash/URL helper exists. Default texture fields are often blank; there is no verified curated minecraft-heads.com asset set applied throughout the requested screens. |
| 29 | Redesigned Homes GUI | Core implemented | Five-slot default with allowance-based expansion, paired beds/dyes, rename/set/delete review, world/location information and pagination exist. Custom textures are optional; rendered acceptance remains. |
| 30 | Fix setup review/configuration mismatch | Core implemented | Reviewed disk baseline, revision checks, preview, stale-draft rejection and regression tests exist. Settings and spawn data still use separate commits, and native end-to-end persistence needs verification. |
| 31 | Correct Folia-aware restart behavior | Core implemented | Reviewed countdown titles, cancel/retry, native-script preflight and explicit external-supervisor mode exist. Folia correctly refuses unsupported native restart. Actual relaunch still depends on a configured host and has not been tested for this build. |
| 32 | New polished console banner | Partial | An ASCII banner with version/platform/Java/module/startup details exists. It is plain logger text, not the requested complete colored typography redesign. |
| 33 | Persistent maintenance mode | Missing | No maintenance command, admission listener, persistent whitelist/bypass policy or optional kick workflow was found. The prompt's reference to an existing system does not make it present in the code. |
| 34 | Incoming TPA accept/deny confirmation GUI | Partial | A pending-request menu opens via /tpaccept and uses left/right click. Incoming requests send chat feedback; there is no configured automatic recipient confirmation screen with separate accept/deny controls. |
| 35 | Every option understandable and functional | Partial | Modular YAML, headers, helpful comments, validation and extensive options exist. Missing features have no options, editor settings remain hardcoded, and some shipped settings have no consumer. |
| 36 | Safe reload without stale work | Partial | Parse/validate-before-publish, backups, review baselines and restart-required settings exist. Queued announcement delivery lacks full lifecycle/revision/permission checks; multifile crash consistency is incomplete. |

### Sections 37–54

| # | Requirement | Status | What exists / what is still missing |
|---:|---|---|---|
| 37 | Large-server performance and bounded state | Partial | Coalesced writes, caches, bounded kit operations and search slices exist. Unbounded retained session/preference state, TPA scans, RTP aggregate admission and unmeasured native save costs remain. |
| 38 | Security / no backdoors | Partial | Explicit permissions, input bounds, validated Discord endpoints and no suspicious remote-execution path found in inspected code. This is not a complete dependency/binary audit or proof of absence of all vulnerabilities. |
| 39 | Commercial-grade private-plugin hardening | Partial | ProGuard renames implementation classes; no hostile guards/PIN locks are added. It is rename-only hardening, not strong anti-reversing protection. The repository's NOTICE still declares GPL-3.0-only, not the requested proprietary notice. |
| 40 | Test the entire project | Partial | 382 automated cases exist, but line/branch coverage and missing systems show that every path has not been tested. |
| 41 | Extreme GUI exploit testing | Partial | Tests cover selected rapid clicks, state changes, dragging, permissions and inventory safety. Current menu package coverage is 19.9%; native every-screen interaction testing remains. |
| 42 | Complete teleport testing | Partial | Strong unit tests cover cancellation, safety, world changes and deferred guards. Complete native multi-player terrain/region acceptance is missing for this artifact. |
| 43 | Complete kit testing | Partial | Strong ledger/item/claim tests exist, including recovery and permission revocation. Commands/rewards are missing; full native editor/save/restart acceptance is not current. |
| 44 | Full economy test matrix including abbreviations | Partial | Decimal bounds, SQL transactions, provider errors and sale recovery have tests. The requested k/m/b/t cases cannot pass because that parser is absent; PostgreSQL was skipped in this build. |
| 45 | Full Folia testing | Unverified / unmet | Earlier builds have historical checks; no full latest-JAR Folia suite or current separate-region multiplayer acceptance. |
| 46 | Full Paper testing | Unverified / unmet | No full latest-JAR native Paper acceptance suite. Earlier smoke tests do not cover all new code. |
| 47 | Full data survival/reload/restart tests | Partial | Real SQLite and repository tests cover important durability paths. Abrupt server loss across all stores and cross-resource commits has not been exhaustively tested. |
| 48 | Stress tests and profiling | Unverified / unmet | No repeatable representative current-artifact TPS/MSPT/CPU/heap/I/O/network-scale benchmark or long-duration leak study. |
| 49 | Complete error audit | Partial | Whole-source pattern searches and targeted exception/rejection reviews were done. Absence of TODO/FIXME markers is not a completed error audit; reflective/provider/native paths remain unverified. |
| 50 | Every dependency reviewed | Partial | Build coordinates, purposes, notices and resolved runtime graph were reviewed. OSV returned no matching records for 23 runtime coordinates. Server-provided APIs, build tooling, binary provenance and native compatibility still need full review. |
| 51 | Backward compatibility and safe migration | Partial | Existing aliases, many YAML defaults/migrations, data preservation and old RTP confirm suffixes are handled. Full upgrade/rollback coverage of every existing installation and multifile crash case is missing. |
| 52 | Whole-product integration | Partial | Major shared services exist. Missing TPA Auto, cooldown options, evidence conversations/webhooks and GUI features prevent the requested end-to-end integration. |
| 53 | Second complete audit after all implementation | Unverified / unmet | It cannot be signed off while the implementation and acceptance testing remain incomplete. This report is a gap audit, not that final sign-off. |
| 54 | Production-ready final acceptance | Unverified / unmet | Missing features, unresolved risks and missing native/performance/visual validation mean the acceptance standard is not met. |

## Important code findings and their consequences

### F1 — ownership-sensitive checks remain outside the relevant player context
Priority: **high verification/repair requirement**. Requirements 2, 36, 38, 45, 52.

- [AnnouncementManager.java:61](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/announcement/AnnouncementManager.java:61) checks viewer permissions before scheduling delivery.
- [PunishmentService.java:150](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/moderation/PunishmentService.java:150) constructs the non-LuckPerms target permission
  predicate, then evaluates it on the staff member's context. Target address/operator state and
  notification viewers also need a reviewed ownership contract.
- [UtilityCommands.java:55](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java:55) schedules the target, then calls authorization that
  can inspect the sender from the target's context.
- [AntiAbuseListener.java:74](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/listener/AntiAbuseListener.java:74) performs permission checks and feedback directly
  in an asynchronous chat event; the precise API/provider contract is not established.

These are unresolved thread-safety assumptions, **not a claim that each call has produced a
native exception**. A permission provider may offer thread-safe cached data; that must be
explicitly established rather than assumed. Move owner-sensitive work to its proper context
or use a documented safe snapshot/provider API, then test separate regions.

Folia's [official ownership rules](https://github.com/PaperMC/Folia#the-new-rules) explain why
a scheduler abstraction alone does not certify every caller.

### F2 — announcements can deliver stale or no-longer-authorized content
Priority: **high**. Requirements 13, 36, 52.

[AnnouncementManager.java:61](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/announcement/AnnouncementManager.java:61) checks permissions only before enqueueing.
The queued callback does not recheck permission, configuration revision, module status or a
closed flag. Reloading/disabling/changing permissions after enqueue can therefore leave an
old delivery eligible to run. Removed group cursors are not pruned during normal reload.
The constructor also starts a global timer even when this optional module is disabled.

This is a real code-path gap, independently of whether a particular permission provider is
thread-safe. Reproduction to add: queue delivery, revoke access or reload/close the manager,
then execute the queued callback and assert no message.

### F3 — RTP bounds work per player, but not aggregate work or elapsed time
Priority: **high for large-server readiness**. Requirements 9, 37, 42, 48.

[DefaultRtpService.java:65](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/rtp/DefaultRtpService.java:65) deduplicates each player's search. It does not impose
a global concurrent-search cap. [DefaultRtpService.java:147](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/rtp/DefaultRtpService.java:147) waits for chunk
completion without a search deadline; a stalled future can retain the pending search until
explicit cancellation, disconnect or shutdown. This is bounded attempt count, not bounded
elapsed time or total cross-player load.

[DefaultRtpService.java:189](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/rtp/DefaultRtpService.java:189) tries integer Y positions only. A valid fractional
surface such as a bottom slab can be missed, although the shared safety validator understands
fractional collision surfaces for home recovery. More retries alone do not solve this.

### F4 — punishment success/enforcement precedes durable acknowledgement
Priority: **high data-integrity risk**. Requirements 21–24, 47.

[PunishmentService.java:116](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/moderation/PunishmentService.java:116) adds the record, enforces it and returns success.
[ModerationRepository.java:94](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/moderation/ModerationRepository.java:94) adds it to memory and queues persistence.
A crash before that queued write can lose an already-enforced/acknowledged punishment.
This is a crash-window finding, not evidence that data has already been lost on your server.

Use a durable append/transaction acknowledgement before reporting durable success, with
defined handling when saving fails. Keep final enforcement on the proper entity context.

### F5 — configuration and setup commits are not crash-atomic as a group
Priority: **high data-consistency risk**. Requirements 30, 36, 47, 51.

[ConfigurationManager.java:461](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/config/ConfigurationManager.java:461) replaces each touched file sequentially.
Caught I/O failures attempt rollback, which is valuable. A process/power failure between
replacements cannot run that rollback and may leave a mixed disk configuration. Configuration
temporary-file writes also differ from the forced writes used by AtomicYamlStore.

[SetupMenuController.java:231](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/menu/SetupMenuController.java:231) saves configuration before committing spawn
storage. The code reports partial failure, but these remain separate transactions. Backups
do not by themselves provide automatic atomic recovery.

### F6 — setup holds a shared location lock through disk persistence
Priority: **medium performance risk**. Requirement 37.

[LocationRepository.java:372](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/storage/LocationRepository.java:372) holds the write lock while saveSnapshot performs
persistence. Although setup calls it from a worker, location reads on player/region threads
can wait for the same lock. Moving I/O to a worker does not eliminate lock-induced blocking.

### F7 — retained player state and ledger history need explicit lifecycle policies
Priority: **medium retention/performance risk**. Requirements 36, 37, 48.

[UserStateService.java:145](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/user/UserStateService.java:145) clears ephemeral reply/spy/activity state but leaves
previous locations, ignore sets, god and vanish state in memory. These maps/sets have no
eviction limit or durable profile-backed lifecycle in this service. This is an unbounded
retention risk, not a measured heap leak or an instruction to delete intended preferences.

[KitLedger.java:380](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/kits/storage/KitLedger.java:380) exposes completed-history pruning, but the production
source search found no caller. Disk retention can grow. The ledger also exposes
discardReview without an integrated owner resolution workflow. Define retention and an
audited reconciliation path; never automatically replay uncertain item/currency outcomes.

### F8 — TPA is not integrated with the requested policy set
Priority: **medium/high functional gap**. Requirements 5, 7, 8, 34, 52.

[TpaCommands.java:83](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/command/TpaCommands.java:83) checks command/module/visibility and creates the request.
There is no ignore/auto-accept/combat-at-creation policy there. The moving player's eventual
teleport uses the coordinator's combat gate; that does not implement every earlier request rule.

[DefaultTpaService.java:45](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/tpa/DefaultTpaService.java:45) has a synchronized request path plus full pending-map
expiry/target scans. It is safer than uncontrolled duplicate requests, but is not an indexed,
large-network request manager with the full requested preferences.

### F9 — real configuration/UI gaps remain
Priority: **medium**. Requirements 10, 17, 26–29, 34, 35.

- [KitMenuController.java:68](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/menu/KitMenuController.java:68) opens saveReview for create/save.
- [KitMenuController.java:227](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/menu/KitMenuController.java:227) exposes price/cooldown settings, while
  permission/icon editing is still directed to definitions.yml.
- [MenuController.java:114](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/menu/MenuController.java:114) supplies RTP destination/world/radius/attempt
  placeholders but no remaining-cooldown placeholder.
- [src/main/resources/modules/teleport/tpa-menu.yml](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/resources/modules/teleport/tpa-menu.yml) declares accept-material and
  deny-material. The current pending menu renders a request icon with left/right-click
  behavior; those separate accept/deny material settings have no rendering consumer.
- Custom texture support is not used by every menu/card renderer.
- Normal in-game rendering, font fallback, GUI scaling, accessibility and sound playback
  have not been checked for this exact build.

The UI/UX review emphasized predictable navigation, clear primary actions, separated
destructive actions, readable sparse layouts, and text explanations alongside red/green
states. It informed these findings; no new UI design or source change was applied.

### F10 — some Folia features are deliberately unavailable
Priority: **scope limitation**. Requirements 2 and 45; earlier user feature requests.

[UtilityCommands.java:161](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java:161) and the adjacent ender-chest path reject cross-player
inventory access on Folia; the nearby-player path also has a Folia guard. These are protective
limitations, not accidental missing registration. Their existence means full feature parity
must not be advertised. Do not remove the guards without a safe implementation.

### F11 — native save checkpoints and aggregate async work need measurement
Priority: **medium/high performance verification requirement**. Requirements 37, 48.

Kit/sale delivery uses Player.saveData on the entity owner context to support crash recovery.
That is an intentional durability trade-off and must not be moved blindly off-thread, but
its region-thread disk cost remains unmeasured under load.

The shared scheduler uses an executor-per-virtual-thread-task model without a global admission
budget. Some callers, notably kits and Discord, add their own limits; that does not prove every
worker-producing path is bounded. Spigot also has a documented synchronous chunk-load fallback.

### F12 — release-security and licensing expectations are only partially satisfied
Priority: **release expectation / supply-chain review**. Requirements 38–39, 50.

[config/obfuscation.pro](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/config/obfuscation.pro) explicitly uses rename-only protection, with shrinking and
optimization disabled, and preserved reflection/API contracts. This avoids risky behavior
changes but is not robust prevention of decompilation. No PIN, hidden unlock, malicious
anti-debugging or hidden licensing server is implemented in that configuration.

[NOTICE](C:/Users/ZenBook/OneDrive/Documents/Development/EssentialsDX/NOTICE) declares GPL-3.0-only. That differs from the requested proprietary notice;
obfuscation does not change the repository's declared license. This report does not make a
legal determination about ownership or relicensing rights, and no license was changed.

No obvious backdoor, credential-stealing code or unauthorized remote command loader was found
in the inspected command/network/reflection paths. This conclusion does not certify every
native binary, dependency, server component or companion plugin.

## What is already genuinely useful

The gaps above do not erase the implemented work:

- Fine-grained command permissions, .others capabilities, protected moderation roles and
  reviewed escalation/revocation policies.
- Strict reload parsing, retained last-good runtime configuration, backups and stale-review checks.
- Actual-position movement cancellation and shared teleport lifecycle guards.
- Configurable home dashboard, reviewed home mutations, persistent destinations and safety recovery.
- RTP per-player deduplication, safe-footprint checks, radius validation and cooperative search slices.
- Real kit serialization, equipment handling, private overflow and a transactional SQLite ledger.
- SQL economy transaction IDs, replay protection, guarded sales and explicit uncertain outcomes.
- Moderation/history records with staff/reason/duration/date/evidence/revocation information.
- Optional bounded Discord chat/presence relay with endpoint validation, redirect refusal and secret redaction.
- Restart title countdowns and explicit handling of native versus supervised restart.
- More useful diagnostics: whole-server JVM heap is labelled correctly, with operation duration,
  queued-write and slow-operation counters rather than invented plugin-only memory measurements.

## Dependency and external-communication audit

The fresh offline runtime dependency report resolved the expected graph. An online
[OSV batch query](https://google.github.io/osv.dev/post-v1-querybatch/) on 15 September queried
the following **23 Maven runtime coordinates**. It returned no vulnerability IDs or pagination
tokens for those exact coordinates. This means no matching advisories were returned at query
time; it does not mean the packages are vulnerability-free or that OSV has complete coverage.

| Resolved runtime family | Exact versions / artifacts |
|---|---|
| Adventure platform, 5 artifacts | adventure-platform-bukkit, adventure-platform-facet, adventure-platform-api, adventure-platform-viaversion, adventure-text-serializer-bungeecord: 4.4.1 |
| Adventure core/text, 10 artifacts | adventure-api, adventure-key, adventure-nbt, adventure-text-minimessage, adventure-text-serializer-gson-legacy-impl, adventure-text-serializer-gson, adventure-text-serializer-commons, adventure-text-serializer-json, adventure-text-serializer-json-legacy-impl, adventure-text-serializer-legacy: 4.21.0 |
| Kyori examination, 2 artifacts | examination-api and examination-string: 1.3.0 |
| Kyori option | 1.1.0 |
| Xerial SQLite JDBC | 3.53.4.0 |
| PostgreSQL JDBC | 42.7.13 |
| Checker Framework qualifier annotations | 3.55.1 |
| HikariCP | 7.0.2 |
| SLF4J API | 2.0.17 |

The Adventure BOM is a version constraint and was not counted as a runtime binary.
The source build separately declares Spigot API 1.21.11-R0.2-SNAPSHOT, PlaceholderAPI 2.12.3,
VaultUnlocked API 2.20 and LuckPerms API 5.4 as compile-only integrations; Java 21; ProGuard
7.10.0 and Shadow 9.6.1 build tooling; JUnit 5.13.4 and Mockito 5.20.0 test tooling.
Those server-provided/tooling dependencies were **not** included in the 23-coordinate runtime
advisory query. Snapshot reproducibility, verification metadata/locking, full transitive
license/provenance review and each integration's native version matrix remain open.

Observed legitimate external paths include configured Discord webhook delivery, configured
SQL connections, proxy plugin messaging and optional integration/provider calls. The shared
custom-head helper assigns validated Mojang texture URLs locally and does not itself fetch
profiles over HTTP; clients may retrieve textures. The inspected project contains no general
OS-process launcher; restart delegates to the server or configured external host behavior.
Native server/provider behavior is a separate audit boundary.

The public Maven coordinates—not source code, configs, passwords, player data or webhook
credentials—were sent for the advisory lookup.

## What must happen before acceptance

1. Finish the Folia ownership/lifecycle review, including permission-provider contracts,
   announcement cancellation and separate-region tests.
2. Close the concrete crash-consistency and retention gaps; provide audited recovery workflows.
3. Implement the missing requested commands and systems, especially abbreviations, Baltop,
   TPA Auto, persistent speeds, maintenance, IP bans and private evidence/webhook workflows.
4. Complete the shared cooldown/display policy, RTP search controls and kit create/editor/reward behavior.
5. Apply and verify one GUI system across all screens, including every actionable configuration key.
6. Run the exact deliverable on Paper and Folia with real separate-region users, permissions
   revoked mid-action, disconnects, full inventories, unusual items, restart/reload and storage failures.
7. Run repeatable sustained load and profiling; retain TPS/MSPT, latency, heap-retention and I/O evidence.
8. Complete the final second audit and publish a requirement-to-test acceptance record.

## Ratings

These are **subjective engineering assessments against the entire attached specification**,
not measured uptime, a completion percentage, or a security certification.

Scale: 0 = absent; 1–3 = major missing capability/evidence; 4–5 = substantial gaps;
6–7 = useful implementation with meaningful remaining work; 8–9 = broad acceptance evidence.
No claim of flawless software follows from any numeric score.

| Area | /10 | Main reason |
|---|---:|---|
| Architecture and modular organization | 7 | Good separation and shared services; lifecycle and cross-service consistency remain uneven. |
| Permissions and staff authorization | 7.5 | Strong explicit capabilities and tests; cross-context checks still need a proven contract. |
| Homes and home dashboard | 7 | Most requested core behavior implemented; full native safety/visual acceptance remains. |
| Shared teleport, movement and combat | 6.5 | Real guards and tests; incomplete display/per-action policy and TPA integration. |
| RTP service and menu | 6 | Improved bounds/safety; fractional discovery, global limits, deadlines and cooldown GUI remain. |
| TPA workflow | 4.5 | Requests/countdowns/pending menu exist; Auto, ignores and incoming confirmation workflow incomplete. |
| Kit delivery and ledger | 7 | Strong item/transaction/recovery guards; owner reconciliation and complete native acceptance remain. |
| Kit creation/editor/browser against the prompt | 5.5 | Browser improved; create flow conflicts, editor incomplete, command rewards absent. |
| Economy | 6 | Useful transactional/provider foundation; abbreviations and Baltop GUI missing. |
| Moderation and evidence | 5.5 | Good roles/history/revocations; durability acknowledgement, IP bans, history clear and evidence workflows missing. |
| Configuration, setup and owner documentation | 7 | Good validation/backups/reviews; dead settings, incomplete controls and crash-atomicity gaps. |
| Reload and crash recovery | 6 | Strong normal-failure handling; queued stale work and multifile abrupt-loss cases remain. |
| Announcements | 3.5 | Multiline/channel support exists; independent timers, command, defaults and lifecycle safeguards incomplete. |
| GUI interaction/design consistency | 6 | Clearer homes/kits/history, but inconsistent renderer/control adoption and hardcoded screens. |
| Rendered visuals and audible sound quality | Not yet rated | No current Minecraft-client visual/audio review; rating this as excellent would be unsupported. |
| Storage and data architecture | 6.5 | SQL economy and kit ledger are real; broader metadata is local YAML and cross-store crash consistency is incomplete. |
| Folia readiness | 4 | Correct scheduler architecture plus known limitations; no full exact-build region acceptance. |
| Paper readiness | 5 | API build and historical evidence exist; complete latest-build native acceptance missing. |
| Performance/scalability evidence | 4 | Useful limits/metrics; no current representative stress or leak measurements. |
| Security engineering | 6 | Good guards and no suspicious inspected path; known risk boundaries and incomplete full audit. |
| Dependency/supply-chain assurance | 6 | Inventory, notices and runtime advisory query exist; provenance/tooling/compatibility review incomplete. |
| Reverse-engineering resistance | 4 | Rename-only ProGuard deters casual reading; no strong demonstrated hardening. |
| Automated testing | 6 | 382 cases and strong focused suites; only 45.8% lines / 39.6% branches, low GUI/command coverage. |
| Native integration / visual / load acceptance | 2 | Historical evidence helps, but the required exact-deliverable matrix is missing. |
| Missing standalone systems listed above | 0 | An absent feature cannot earn implementation credit from unrelated existing systems. |
| **Overall compliance with this full prompt** | **4/10** | **Meaningful foundation, but too many explicit requirements are missing or partial.** |
| **Current production-release readiness** | **3/10** | **Acceptance is blocked by unfinished features, unresolved risks and missing live validation.** |
