# EssentialsDX 0.4.2 — audit and debug findings

> Historical 0.4.2 audit. The fixes and their verification are in [0.4.3-beta.1](DEVELOPMENT_VERIFICATION_2026-11-08_BETA_FIXES.md).

November 6, 2026. **Eleven confirmed defects remain open.** This was an audit,
not a repair release: production source/resources and published JARs were not
changed. New reproduction tests are kept outside `src` in a private audit folder.
Failing expectations are retained. No claim of finding every possible bug,
universal Folia compatibility or production certification is made.

## Identity, scope and results

- Version: `0.4.2-SNAPSHOT`; public standalone filename `EssentialsDX-0.4.2.jar`.
- Standalone SHA-256: `1516d963e172f4ce899536cdfb12db457768c8be5d76c5b1ec2e41cac9454a03`.
- Regional-preview SHA-256: `7f01873a0ee10a244814466168f286d3358474d2c00545cff0af7cb577eaa8c9`.
- All **408** frozen build/source inputs matched the published checkpoint and
  tested build mirror. Inventory: **172 production Java files**, **26,329 physical
  lines**, **120 standalone canonical commands**, **29 gated modules**, **63 YAML
  configuration resources**, and a separate **20-label regional descriptor**.
- The [command inventory](COMMAND_AUDIT_0_4_2.md) maps all 120 bindings, permissions,
  modules and handlers. It is an accountability inventory, not 120 full success-
  and-failure native certifications.
- A forced, uncached test execution in an isolated build directory passed
  **1,459 tests /150 suites**, with **zero failures, errors or skips**, including
  real PostgreSQL tests. Both packaging verifiers passed; 305 internals are renamed.
- JaCoCo baseline: **67.06% line coverage**, **54.07% branch coverage**. These are
  measured code coverage, not percentages of features proven correct.
- Additional independent probes reproduce the defects below. The optional-PAPI
  probes use an instrumented API collaborator, not a live PlaceholderAPI server.
  The kit ordering probe uses a real SQLite kit ledger and instrumented dispatch.
- New native tests use the **exact published standalone JAR**, real LuckPerms
  5.5.87, separate disposable **Paper and Folia 1.21.11** servers and two protocol
  clients. Both reproduce B1 and B2. Both servers shut down cleanly. They did not
  throw an unexpected command/event exception in those completed probes; their
  success-looking messages nevertheless expose functional defects.

The broad review covered command routing/aliases, permission and module gates,
deferred callbacks, inventory actions, configuration publication, file/SQL
durability, teleport ownership and cancellation, regional integration, moderation,
messaging, integrations, shutdown and retained state. This is not a claim that
every line, argument, item, GUI gesture, race or dependency was exhaustively proven.

## Confirmed defects

### B1 · High · Frozen players can escape using `/spawn`

Source: [ModerationListener.onTeleport](../src/main/java/com/dravorax/essentialsdx/listener/ModerationListener.java#L90).

Native reproduction on **Paper and Folia 1.21.11**:

1. An ordinary non-OP player receives only the normal `/spawn` permission.
2. Console applies a durable FREEZE, with `prevent-frozen-movement: true`.
3. The player runs `/essentialsdx:spawn`.
4. The five-second warm-up completes and the player moves **32 blocks** to spawn,
   receiving a teleport-complete message while the freeze is still active.

`onMove` checks freezes, but native teleports use a separate teleport event handler,
which checks jail only. The independent listener probe reproduces the missing
freeze check. This is a freeze-enforcement bypass, not a ban or command-permission
bypass. Other teleport paths share this unguarded listener; only `/spawn` was
newly reproduced natively here.

Repair direction: define freeze teleport exceptions, enforce the policy on
`PlayerTeleportEvent` and test `/spawn`, homes, RTP, TPA, portals and staff overrides.

### B2 · Medium · A writable book cannot be titled and signed

Source: [ItemCommands.book](../src/main/java/com/dravorax/essentialsdx/command/ItemCommands.java#L274).

Both native platforms reproduce:

1. Hold a fresh writable book.
2. Run `/book title AuditTitle`.
3. It reports that the text exceeds the length limit, although this is an ordinary
   ten-character title.
4. `/book sign` then says a title is required; the item remains a writable book.

The native writable-book metadata rejects `setTitle`; the handler treats every
false return as excessive length. The separate native API observer also records
`accepted=false, retained=false`, so this is not an inventory-packet guess.

Repair direction: implement a draft/signing workflow that creates the appropriate
signed-book metadata, preserves pages and author, and reports actual invalid input.

### B3 · Medium · One unavailable kit reward blocks later valid rewards

Source: [KitCommandRewards.process](../src/main/java/com/dravorax/essentialsdx/kits/KitCommandRewards.java#L101).

Commit two grants with command rewards: first for a kit the player can no longer
access, then for a still-allowed kit. `resume` reads the pending commands in order.
When the first reward is disallowed, `process` ends the whole scan. It leaves that
entry pending, so later resumes encounter it again and never reach the valid reward.

The real-SQLite probe reproduces this; the positive control dispatches both rewards
exactly once when both kits are allowed. No duplicate item grant was demonstrated.

Repair direction: skip/defer unavailable entries without consuming their dispatch
reservation, while processing other eligible rewards with a bounded scan.

### B4 · Medium · A queued private message ignores a newly enabled `/ignore`

Source: [MessagingCommands.deliver](../src/main/java/com/dravorax/essentialsdx/command/MessagingCommands.java#L70).

The sender checks the recipient's ignore set before scheduling delivery. If the
recipient enables `/ignore Sender` before its queued callback runs, the callback
still sends the private content. It does not recheck ignore or messaging settings
on the recipient's owner. The independent staged-callback probe reproduces the
disclosure after ignore is enabled.

Repair direction: recheck recipient-side privacy policy at delivery. Define sender
acknowledgement semantics so a queued message is not represented as confirmed delivery.

### B5 · Medium · Other-player balances are disclosed after permission revocation

Source: [EconomyCommands.economyTask](../src/main/java/com/dravorax/essentialsdx/command/EconomyCommands.java#L232)
and [respond](../src/main/java/com/dravorax/essentialsdx/command/EconomyCommands.java#L260).

Start `/balance Target` with `.balance.others`, allow its SQL read to complete,
then revoke `.balance.others` before the owner response runs. The result is still
sent. Permission is checked before the asynchronous read, but the response has no
final access check. The independent probe reproduces this with an explicitly
staged response; an initial-denial control correctly blocks all queries.

This is a delayed read-disclosure defect, not proof of an unauthorized money
mutation. Already committed payments should not be rolled back merely because
their acknowledgement is delayed.

Repair direction: reauthorize private read responses on the actor owner before
disclosing them, including the extra `.others` permission and current module state.

### B6 · Medium · Disabling first-join routing does not cancel a delayed spawn

Source: [PlayerLifecycleListener.routeJoinSpawn](../src/main/java/com/dravorax/essentialsdx/listener/PlayerLifecycleListener.java#L120).

A first join captures the selected spawn and queues the configured delayed
callback. If `first-join.enabled` becomes false before it runs, it still requests
that teleport. The callback only rechecks the overall Spawn module flag; it does
not recheck the first-join policy, configuration revision or reviewed destination.
The independent listener probe reproduces the stale request.

Repair direction: revalidate the precise routing policy/destination before
submitting automatic movement. Keep integrated worker arrivals under SDK ownership.

### B7 · Medium · Disabling Moderation leaves its live enforcement active

Source: [ModerationListener](../src/main/java/com/dravorax/essentialsdx/listener/ModerationListener.java#L45)
and its [movement handler](../src/main/java/com/dravorax/essentialsdx/listener/ModerationListener.java#L77).

With `modules/moderation/config.yml:enabled: false`, an existing frozen player is
still pushed back by the listener. Ban, mute and jail lookups also do not consult
the module flag. The listener is registered regardless of that flag, while the
command registry blocks moderation commands, including revocation commands.

The independent movement probe confirms this behavior. This is a configuration/
module-semantics defect: an owner cannot assume the feature is disabled simply
because its module is off. It does not imply that enabling/disabling should
silently delete or revoke durable punishment records.

Repair direction: define and document an explicit enforcement-retirement policy,
honor it consistently, and retain a deliberate audited way to remove restrictions.
Do not accidentally release all punishments as an undocumented side effect.

### B8 · Medium · Placeholder output bypasses nickname formatting restrictions

Source: [NicknameCommands.nick](../src/main/java/com/dravorax/essentialsdx/command/NicknameCommands.java#L78).

With permitted MiniMessage/placeholder formatting but `allow-gradients: false`,
use a placeholder whose expansion produces `<gradient:red:blue>Nickname</gradient>`.
The raw placeholder passes the precheck; the expanded gradient reaches the nickname
save boundary. The same problem applies to legacy `&cNickname` when legacy colours
are disabled. After expansion the handler rechecks RGB only, despite its comment
promising the same policy on expanded text.

Both independent probes reproduce entry to the durable-save boundary. They use an
instrumented PAPI collaborator; these are policy tests, not a new live-PAPI install.
The player still needs the appropriate nickname/formatting permissions.

Repair direction: apply every configured formatting rule to the expanded value,
preferably through one shared validator, before parsing or committing it.

### B9 · Medium · Cross-player nickname placeholders run before the target-owner callback

Source: [NicknameCommands.placeholders](../src/main/java/com/dravorax/essentialsdx/command/NicknameCommands.java#L240)
and its [caller](../src/main/java/com/dravorax/essentialsdx/command/NicknameCommands.java#L78).

`/nick Other %placeholder%` invokes PAPI with Other's player context immediately
on the invoking actor's command thread. `AuthorizedTargetAction` schedules the
target only afterward, at the save boundary. The independent instrumented API
probe confirms the expansion is called before any target-owner task executes.

On Folia, an expansion that reads Other's mutable entity/world state can therefore
run on the wrong region. Actual outcome depends on the installed expansion;
no live third-party expansion or native Folia exception was substituted for this
boundary probe. Reflection can hide its failure by returning the original input.

Repair direction: authorize on the actor owner, expand target-context placeholders
on the target owner, then revalidate policy and the deferred save admission.

### B10 · Low · The global PlaceholderAPI switch does not stop nickname expansion

Source: [NicknameCommands.nick](../src/main/java/com/dravorax/essentialsdx/command/NicknameCommands.java#L78)
and [integrations.yml](../src/main/resources/integrations.yml).

Start with `placeholderapi.enabled: false`, while PAPI itself is installed/enabled
and the nickname module allows placeholders. Nickname input still invokes PAPI.
The global setting prevents registering EssentialsDX's expansion at startup but
is not checked by the nickname path, contrary to the configuration's described
relationship between the switches. The instrumented API probe confirms the call.

Repair direction: consistently honor the global switch or narrow the setting's
documented scope and name so owners can predict which calls remain enabled.

### B11 · Medium · A regional drain timeout leaves the database pool without later cleanup

Source: [RegionalEssentialsDxPlugin.onDisable](../src/main/java/com/dravorax/essentialsdx/regional/RegionalEssentialsDxPlugin.java#L163)
and [PlayerWriteQueue.close](../src/main/java/com/dravorax/essentialsdx/regional/PlayerWriteQueue.java#L25).

Block a real queued write longer than the ten-second drain deadline and disable
the regional plugin. `writes.close()` throws, so the following `ledger.close()`
in the same try block is skipped. Release the write afterward: the queue terminates,
but there is no continuation that closes the pool. The dedicated probe uses the
real queue/deadline and an observed ledger-close boundary, and reproduces the
missing cleanup after the write has finished.

Keeping the pool open while accepted writes are still running is deliberate and
safer than tearing it down underneath them. The defect is that it never closes
after they finish. This can retain connections/housekeeping resources during an
in-process disable; a terminating server process ultimately releases its OS
resources. This is not a measured whole-server heap leak or a production load test.

Repair direction: retain ownership of a deferred drain-and-close task, close the
pool exactly once after settlement, and test timeout/interruption/error shutdowns.

## Rejected hypotheses and retained observations

- **Non-item regional icons:** `RegionalSettings.parse` alone accepts `WATER`,
  and native item creation rejects it. However, ConfigurationManager's broader
  visual validator rejects it before the actual worker can start. The initial
  narrow-parser failing probe is preserved but **excluded from the defect count**.
  A separate control verifies the upstream protection. Harden the parser if useful,
  but do not describe this as a reproduced runtime-menu bug.
- **Restart permission/settings after acceptance:** the restart guide explicitly
  says an accepted countdown continues on initiator disconnect and other settings
  apply to its next run; module/command disabling and cancellation remain the
  documented stops. The existing behavior matches that contract and is not counted.
- **Disabled speed restoration:** the existing tests/documentation deliberately
  avoid altering other plugins' speeds when the feature is disabled. This was
  not converted into a new bug from a hypothetical native saved-speed scenario.
- The **November 4 Paper regional home-confirmation timeout** remains unexplained.
  Its unchanged-artifact repeat passed. This audit did not reproduce that exact
  integrated-worker failure or declare it fixed.
- `UserStateService` still retains previous-location, ignore and some toggle data
  for historical UUIDs after quit. This was already documented as a retention
  concern; no new large-network heap or out-of-memory result is claimed here.
- Other documented limits remain: complete feature/platform/version acceptance,
  sustained load/retention, transfer-crash/power-loss boundaries, actual-host
  restart and rendered/audio review. Missing cross-backend TPA and other regional
  stateful adapters are feature gaps, not newly discovered defects.

## Feature-wide coverage and limits

| Area | Review/checks used | Important boundary |
|---|---|---|
| Command routing, aliases, modules, permissions | All 120 bindings inventoried; shared installation/registry/permission suites; deferred access review | Shared dispatch tests mock handlers; B5, B7 remain |
| Homes, warps, spawn, back, RTP, TPA, combat/cancellation | Service/coordinator/terrain/safety/configuration suites; real regional PostgreSQL suites; native frozen `/spawn` | B1/B6; no new complete RTP terrain or integrated transfer-crash run |
| Items, books, enchantments, hats, lore, skulls, portable workstations | Handler/API/serialization/validation review and baseline suites; native book probes | B2; not every item component or native recipe tested |
| Kits, editor, preview, equipment, overflow, upgrades, command rewards | Kit/item/menu/SQLite suites; independent ordered-command probe | B3; command effects are not exactly-once SQL transactions |
| Economy, sales, recovery, leaderboards, Vault | Actual SQLite/PostgreSQL baseline suites, native-regression history and new delayed read probe | B5; no new native crash matrix or actual external provider installation |
| Moderation, punish/history/case GUIs, evidence, maintenance, IP bans | Ledger/policy/outbox/case/access suites and enforcement review; native freeze | B1/B7; ranks are not atomic with external provider changes |
| Messaging, ignore, staff chat/spy, vanish, nicknames | Privacy/owner/deferred-output review, baseline suites, independent probes | B4/B8–B10; optional PAPI collaborator is instrumented |
| AFK, joins/quits, welcome, announcements, countdown, time, hub/network | Configuration/event/scheduler review and baseline suites | B6; no rendered/audio review or real proxy hub/restart host test |
| Configuration, setup/admin/reload, backups, migration, file recovery | Full configuration/setup/backup/journal/crash-probe suites; boundary review | Native rendering and every real filesystem failure are not certified |
| Regional API, homes/warps, SQL fences, capture/restore, queues/cleanup | Contract/settings/provider/travel/terrain/real-PG suites; timed shutdown probe | B11; no new full regional native platform matrix |
| Packaging, security and diagnostics | Both packaging verifiers; source/artifact identity checks; dynamic command/reflection/network call-site review | Dependency advisory scanning, formal security proof and retained-heap profiling were not performed |

No hidden OP grant, independent shell launcher, remote-code download or undisclosed
outbound client was identified in the reviewed production call sites. Configured
Discord HTTP, proxy plugin messages, approved SDK calls, privileged commands and
the native/supervised restart path are explicit features. This finding is not a
guarantee that no security defect or backdoor could exist in every dependency.

## Evidence handling

Private evidence is in `private/audit-20261106/`. It includes source/command
inventories, baseline and independent XML/HTML/coverage reports, exact native
JAR hashes, event logs, server logs, reproduction source and final verification.
Test-only native/PAPI collaborators are absent from product sources and JARs.

Preliminary runs are not hidden: the first baseline was restored from Gradle's
test cache and was not called a new execution. A subsequent uncached run and an
overlapping probe shared a binary-results directory and failed during report
generation. A mirror-refresh/compile overlap also produced a temporary fixture
compile error. The retained logs are infrastructure failures, not plugin findings.
The final full suite used a separate build directory and passed; focused probes
use their own directory, with original source hashes rechecked after the refresh.
The first native Paper freeze check timed out parsing coloured console output;
the corrected harness completed on both Paper and Folia and retained its failures.
The first headless upstream-material control lacked Bukkit's native registry;
its corrected version models only material metadata, with the separate native
observer establishing WATER's real rejection. That fixture exception is not
counted as a product defect.

No production repair or replacement JAR is included in this audit. B1–B11 need
fixes and targeted regression/native checks before they can be marked resolved.
