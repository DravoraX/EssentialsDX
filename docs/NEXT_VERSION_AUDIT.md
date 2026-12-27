# EssentialsDX next-version audit

Status: **in progress — targeted teleport/RTP repairs are being implemented and tested.**

The complete 54-section request has been read. This log records inspected areas and open
findings; it is not a claim that every file, native scenario, or requested feature has
completed the first audit or the required final second audit.

This document is the working evidence log for the next-version overhaul. It intentionally
does not claim that a feature is production-ready merely because it compiles or has a mock
test. Findings are rechecked after their fixes and then moved to the verification record.

## Audit baseline

- Source and resource files inspected from the project working tree.
- Isolated build mirror matched the working tree byte-for-byte before the test run.
- `test --rerun-tasks --no-build-cache` on 2026-09-14: **354 tests, 0 failures, 0 errors,
  1 skipped** (the skipped case is PostgreSQL-dependent).
- No running Paper, Folia, Purpur, Spigot, or proxy fixture was available for a native
  integration test. Mock/unit results are never substituted for that coverage.
- The inspected Discord webhook path is opt-in and restricts endpoints to Discord HTTPS
  webhook URLs. Other legitimate network paths include configured PostgreSQL connections
  and profile/integration APIs; this is not a whole-dependency network/security certification.

## Architecture inventory

The project currently contains 169 production files (about 21.7k Java/resource lines) and
64 test files (about 5.9k Java lines). It is organised around a shared platform scheduler,
configuration manager, module switch manager, messaging/theme layer, location/profile/
moderation repositories, SQL/YAML economy services, teleport services, kit ledger, menus,
listeners, integrations, and API service registration.

Every shipped YAML file has a comment header. The configuration manager owns 50 bundled
YAML files, validates all of them before publishing a reload, preserves the last accepted
configuration, creates verified backups before an accepted change, and identifies
restart-required changes. This is a strong baseline, but it does not make every individual
module setting semantically validated yet.

## Confirmed findings

### Open — Folia ownership checks outside a player's entity scheduler

Several broadcast-style systems enumerate `Bukkit.getOnlinePlayers()` and call player
methods before they are on that viewer's entity scheduler. Confirmed examples are
`AnnouncementManager` group permission checks and `PunishmentService` staff-notification
permission checks before `runEntity`. AFK and other visibility paths require individual
context review and are not all established violations. On Folia this needs a deliberate
snapshot/owner-callback design. The repair must re-check permission, module/config revision,
and lifecycle state inside the owning entity callback.

### Automated checks passed; native verification pending — meaningful movement cancellation

The baseline forwarded only block-coordinate changes. The replacement compares actual
position against the origin, has independently validated horizontal/vertical tolerances,
handles missing/different worlds and non-finite coordinates, and ignores yaw/pitch. It covers
countdowns, local destination validation and RTP preparation through the shared coordinator.
An already-started native teleport cannot be safely undone. Native event/region testing remains.

### Automated checks passed; native verification pending — central PvP teleport protection

The baseline had no central combat gate. New session-only tags cover uncancelled positive
damage attributed to another player, including projectile shooters. The victim is handled
on the damage-event context; attacker work is dispatched to that player's entity scheduler.
Configured reasons are blocked at request and transfer checks; pending preparation/countdown/
validation is cancelled. The new bypass defaults to false, even for OP. Tags expire lazily
and are cleared on quit/shutdown. This is not a combat-logout punishment implementation.
TPA request creation still needs the broader preference/ignore/combat workflow audit.

### Automated checks passed; native verification pending — RTP radius and direct-menu fixes

When a world border is smaller than `minimum-radius`, `DefaultRtpService.candidate` silently
reduces the minimum to `maximum - 1`. A request configured for a 500-block minimum can thus
land 33–34 blocks from the border centre. The new geometry snapshot rejects an impossible
annulus before preparing/loading chunks and validates the actual snapped block-centre radius.
It retains the inscribed-circle/16-block-border-margin policy and bounded retries. Equal
minimum/maximum radii are rejected instead of silently widened.

**Still open:** candidate validation currently examines integer Y positions only, so fractional
safe surfaces such as slabs are not discovered by RTP even though the shared safety validator
can reason about them.

The no-argument selector-disabled branch is now explicit about using the default destination.
Correction to the initial finding: `CommandContext.argument(0)` is bounds-safe and returns
an empty string, so the earlier claim of an argument-index/internal error was unsupported.
World cards and named commands now start the search directly. Legacy two-argument commands
ending in `confirm` remain accepted; obsolete confirmation-menu settings are ignored.

### P1 — announcements have one global interval, not per-group scheduling

`content.yml` supports multiline chat, titles, action bars, sounds and permissions. However,
`AnnouncementManager` uses one global repeating interval and advances every enabled group on
each tick. It needs independently timed groups, a snapshot lifetime/revision check for queued
deliveries, and cursor eviction when a group is removed on reload.

### P1 — normal teleport defaults are obscured for operators

The shared teleport delay exists and defaults to three seconds, but
`essentialsdx.teleport.delay.bypass` and `essentialsdx.teleport.move.bypass` both default to
operator in `plugin.yml`. Testing while OP therefore appears instant and uncancellable. The
new policy needs explicit per-reason delays (with a documented non-instant player default),
then tests for normal players and each bypass—not an accidental removal of an intentional
staff bypass.

### P1 — essential persistence is split by data type

The built-in economy supports YAML, SQLite, and PostgreSQL transactional storage. Kits have a
local SQLite ledger. Locations, profiles, moderation records, and player preferences remain
local YAML. That means the project does **not** yet provide shared network storage for all
state. SQL economy sales also call `Player.saveData()` on the owning entity thread for a
durability checkpoint; this protects against one class of loss but needs measured native
server tests because it can consume region-thread time.

### P1 — requested features absent rather than merely misconfigured

No implementation was found yet for `/tpaauto`, `/walkspeed`, `/flyspeed`, persistent speed
profiles, `/countdown`, IP-ban enforcement, `/clearhistory`, or the requested punishment
evidence conversation. `/speed` only changes whichever speed mode is active and is not
persisted. `/baltop` renders chat output only. Compact numbers (`20k`, `1m`, `2.5b`) are not
accepted by the current decimal parser.

### P1 — TPA pending requests are not indexed for scale or preferences

`DefaultTpaService` safely represents a request but linearly scans the pending request map
for target lookup and expiry removal. Ignore state is not wired into TPA and there is no
persistent auto-accept preference. The refactor needs bounded per-sender/per-target indexes,
expiry removal, ignore/combat/cooldown checks before creation and acceptance, and disconnect
cleanup.

### P2 — user/session maps need an explicit retention policy

`UserStateService` retains several UUID-keyed maps after quit (including ignored-player and
location state), while other maps are cleared as ephemeral. Some state is correctly intended
to survive a session, but it is neither persisted nor bounded. The repair must decide each
state's intended lifetime, move durable preferences to player profiles, and clean session-only
entries on disconnect.

### P2 — GUI flow is generally safe but needs a common design contract

Home and kit controllers already protect terminal actions, re-check permission, and use
review/confirmation screens. The UI audit will unify empty/locked/disabled states, title
hierarchy, navigation positions, destructive-action separation, and centred sparse layouts.
The menu work will preserve configurability and the established small-caps typography rather
than hard-code an aesthetic. Colour alone will not be the only indicator of a destructive or
locked action.

### Review required — anti-abuse prefix semantics and numeric validation

Anti-abuse command/login prefix matching can match `/open` when configured with `/op`.
Some settings explicitly document prefixes, so this is not automatically a defect and must
not be silently changed to exact matching. Review naming, examples and numeric bounds before
choosing a backward-compatible exact-root option.

## Verified strengths to preserve

- YAML reload parsing occurs before runtime publication; malformed YAML reports a safe
  file/line/column hint and preserves the previous active configuration.
- Configuration review requires a current disk baseline, writes verified backups, and exposes
  restart-required items.
- YAML persistence uses forced temporary files, verified `.bak` snapshots, and refuses to
  overwrite corrupt existing YAML.
- Kit claims use a bounded SQLite ledger, per-player operation admission, private overflow,
  durable review states for uncertain cross-resource outcomes, and permission rechecks.
- Local teleports preload/check their footprint and use region/entity scheduler hand-offs.
- Discord delivery is opt-in, bounded, outbound-only, redacts secrets from diagnostics, and
  refuses redirects and unsafe webhook host/path forms.
- Moderation already has action permissions, rank protection, role maximum durations,
  evidence requirements for configured serious types, escalation preview/recheck, and audited
  revocation fields. The requested workflow extensions must build on these protections.

## Verification plan before release

September 15 checkpoint: `test verifyObfuscatedJar` completed successfully in 4m 12s using
Java 21. **382 tests in 68 suites: 381 passed, zero failures/errors, one PostgreSQL integration
test skipped** because no test database was configured. All 239 source/resource/test files
matched the isolated build mirror by SHA-256. Packaging checks verified 187 renamed classes,
retained public entry points/resources/notices, and no packaged Java sources or mapping.
The new tests cover radius geometry, direct RTP routing, movement during countdown/search/
validation, PvP event attribution/owner dispatch, tag expiry/cleanup, bypass revocation,
invalid configuration rollback and preserved empty reason lists. No native server was run.

Artifact: `dist/development-20260915-teleport/EssentialsDX-0.1.0.jar`.
SHA-256: `4d43b210254dc2458ecb7a2b99e87dc6b14f69ca8181e464eb3763c81470397c`.
This is a targeted development checkpoint, not completion of the full 54-section request.

1. Add deterministic unit tests for every confirmed defect and every new policy branch.
2. Add transaction/crash-recovery tests for payments, sales, kits, profile/location/moderation
   writes, malformed data, and migration rollback.
3. Run Paper and Folia integration fixtures with separate player regions; exercise movement,
   combat, RTP chunks/borders/dimensions, menus, permission revocation, disconnects, and
   shutdown mid-operation.
4. Run sustained concurrent load tests with profiler captures; publish operation latency,
   queued writes, scheduler task count, and server-JVM memory labelled correctly.
5. Repeat the full static and behavioural audit after the fixes. A release is blocked until
   native platform coverage and the outstanding audit items are resolved or explicitly marked
   as platform limitations in documentation.
