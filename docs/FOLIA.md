# Folia support

EssentialsDX declares `folia-supported: true` because region ownership is part of its architecture, not only its plugin metadata.

## Scheduling model

The 0.4.0 regional preview uses a separate bootstrap. Player authorization,
countdown presentation, movement cancellation and menu actions stay on the
player's owner. Each worker has one bounded native terrain search; collision
reads stay on its owned destination chunk and its chunk lease is released before
retry. Shared PostgreSQL writes/capture use four bounded FIFO stripes, while one
lightweight timer polls travel/search/health. All final movement goes through the
approved MultiRegionDX SDK with safety checks enabled. The regional variant does
not activate legacy standalone player stores or automatic join/respawn movement.
See [regional scope and restrictions](MULTIREGION.md); scheduling implementation
alone is not integrated Folia, load or crash-recovery certification.

0.3.4 vanish bypass changes are reconciled using the existing global indicator
timer. Each viewer has at most one pending visibility-check task, executed on
that viewer's owner, including permission-provider calls. Changed bypass or
hide settings refresh current vanished targets; unchanged policies do not
repeat native hide/show operations. The online-only cache is pruned and cleared
on shutdown. Normal reconciliation is within 20 ticks plus owner scheduling;
busy/paused regions can take longer. This is bounded eventual visibility, not
an atomic transaction with LuckPerms permission changes. Join/toggle paths still
refresh independently. No additional per-player repeating timer is created.

0.2.16 shared warp/RTP/TPA views bind immutable owner/revision metadata and admit
one next-owner-tick action per view. Foreign viewers and transfer shortcuts cannot
schedule its captured callback. Access/settings are checked again after closing,
and stale/replaced/retired views do not execute. This adds no global per-player
session cache or repeating task. Warp warm-up checks run on the traveller's owner;
stable request IDs and target UUID/name snapshots keep existing TPA ownership
boundaries intact. These menu/core paths passed scoped four-platform checks, not
the complete Folia feature/version/load matrix.

0.2.15 `/realname` resolves committed immutable nickname profiles and stable online
account metadata; it does not read another region's mutable display name or fan
out one task per online player. Vanish/native visibility checks stay with the
viewer. `/inspect` samples both current and modified maximum health on the target
owner and returns its private snapshot through the existing actor-owner access
recheck. These are scoped fixes, not universal Folia certification.

- Background file I/O and plugin-owned SQL work use Java virtual-thread workers. Startup loading and final shutdown flushes can still wait for storage; native player-save checkpoints stay on the entity/main thread.
- RTP coordinate generation is a bounded, pure calculation performed inline in the search's current callback. It does not start a separate virtual-thread task for every candidate.
- Paper/Spigot world and entity work goes through the normal Bukkit scheduler.
- Folia global work uses `GlobalRegionScheduler`.
- Destination block/chunk checks use the destination region scheduler.
- Player reads, presentation, and teleports return to that player's entity scheduler.
- Portable workstations build and open native menus on the player's entity scheduler, without placing a block or requesting a chunk. GUI click navigation waits until the next entity tick.
- Scheduled callbacks are guarded after disable, cancellation handles are idempotent, and runtime failures are logged with context.

Folia-only types are reached behind a small reflection adapter. This prevents class-linkage failure on Spigot while still invoking verified Folia method signatures. Reflection failure is fail-closed: EssentialsDX does not move world/entity work onto an unsafe thread as a fallback.

Teleport countdown state is detached from world state. Movement events compare physical displacement against configurable small tolerances and cancel an atomic operation while it is still cancellable; rotation alone does not cancel. RTP captures player state on the entity scheduler, generates bounded candidates, requests Paper's asynchronous chunk load where available, checks terrain on the owning destination region, then returns to the entity scheduler. Searches are coalesced per player and final local movement rechecks current module/permission/destination guards. TPA acceptance transitions atomically; GUI confirmation consumes only the reviewed request identity, not a replacement request with the same sender name.

Cancellation cannot undo a native teleport or external handoff after it starts. Shutdown abandons pending plugin callbacks without claiming to reverse native movement. Public player-facing service entry points also require the caller to own the player; a completion stage is not a promise that every part of the call runs asynchronously. Integrators must reschedule Bukkit work from continuations as described in [API.md](API.md).

AFK, vanish presentation, and announcements each use at most one lightweight global repeating task—not one task per player. The announcement module is disabled by default. `/essentials debug` exposes the resulting counters; the September 4 fixture reported three tasks and zero active async work while idle. Counts depend on configuration and current operations.

## Deliberate Folia restrictions

`/near` does not scan and read remote entities on Folia. Cross-player `/invsee` and `/enderchest` access require the ownership checks documented above. Regional 0.4.24 named cameras require the same worker, the same managed region, and native Folia ownership of both tracked entities at attachment. The viewer's owner monitors the session and releases the camera on authority or ownership loss. Standalone Folia retains its existing camera exit behavior.

Full ownership certification is not claimed. Cross-player heal/feed/fly/god/speed/ping,
inventory clearing and game-mode actions now recheck the actor's permissions on the
actor's owner before dispatching the mutation to the target's owner. Authorization
expires after one second; stalled targets fail closed. This avoids calling a permission
provider from another player's region, but is not an atomic transaction with external
LuckPerms changes between the two callbacks. Reload/storage administration also uses
owner-thread permission checks. The [0.2.10 checkpoint](DEVELOPMENT_VERIFICATION_2026-10-14_GATES.md)
passed real LuckPerms 5.5.87 contextual world grants, thirteen queued cross-region
utility revocations and revocation during a persistent-speed save. An already-admitted
preference may commit, but revoked runtime application fails closed with explicit
feedback. Broader role/action and post-authorization races remain release gates;
this does not make provider changes atomic with dispatch or SQL commits.

Punishment target permission/address snapshots and enforcement also use the target
entity scheduler; actor permission checks and responses use the actor's owner.
Durable moderation/case commits run on bounded background work, before success is
acknowledged. Event-time enforcement reads the indexed cache, not SQLite. Queue
deadlines and reviewed-history comparisons reject stale submissions; these still
cannot make an external permission-provider change atomic with a SQL commit.

RTP and local teleport validation now retain reference-counted chunk tickets for each
bounded footprint. A completed async generation future alone is not sufficient to make
a Folia chunk readable on a later callback. Leases wait for ticket promotion, keep the
footprint available across validation/handoff, and release on completion, rejection,
cancellation or shutdown. `/edx debug` reports retained chunks; idle settled operations
should return this number to zero. Terrain ownership is still checked before block reads.

Spigot does not expose Paper's asynchronous chunk API, so its RTP and local-teleport compatibility paths load destination chunks on the main scheduler. This can cause tick stalls when chunks must be generated; it is not an asynchronous-chunk-loading guarantee on Spigot. Paper and Folia take the asynchronous path. A missing required Folia chunk/teleport API fails the operation instead of falling back to unsafe synchronous movement.

0.2.9 RTP now defaults to `spigot.require-pre-generated-neighborhood: true`:
a generated view-distance margin is checked before loading a candidate. Spigot
owners must pre-generate destination areas and margins. Explicitly disabling the
option restores synchronous-generation risk; it does not supply an async API.
Native sale and kit checkpoints still call `Player.saveData` on the player's owner.
A bounded worker read verifies the saved receipt before SQL acknowledges the
inventory debit, delivery or XP charge.
Kit CONSOLE reward commands run globally; whitelist only commands whose own
implementation schedules entity/region work correctly on Folia. The plugin cannot
repair unsafe scheduler assumptions in arbitrary third-party commands.

0.2.14 routes glow/sudo/inspect through the same actor-owner authorization and
bounded target-owner handoff as deferred utilities. It snapshots inspect data only
on the target owner, returns replies to the actor and rechecks private-view access
before delivery. Configuration revision/command changes invalidate queued actions.
This does not make arbitrary sudo downstream commands Folia-safe or make permission
provider changes atomic with target work. Existing cross-entity restrictions remain.

## Historical runtime verification — September 4, 2026

For the September 30 0.2.1 checkpoint and its isolated native checks,
see [destination/bridge verification](DEVELOPMENT_VERIFICATION_2026-09-30_DESTINATIONS.md).
The later [0.2.2 history-archive verification](DEVELOPMENT_VERIFICATION_2026-09-30_HISTORY.md)
has its own acceptance boundary. Historical results
below do not imply that all features or integrations passed on the newer artifact.

For the September 9 Kits/Signs/Discord increment, see [module verification](MODULES_RELEASE.md). Its Folia 1.21.11 native kit round-trip is distinct from the historical multiplayer command workload below and does not remove the documented ownership restrictions.

The observations below belong to the September 4 build and fixtures. They are retained as historical evidence, not as proof that a later artifact passed the same checks. See [AUDIT_REPORT.md](AUDIT_REPORT.md) for the current audit's exact results and remaining limitations.

The hardening build additionally passed startup, /edx doctor, performance output and shutdown smoke checks on
Folia 26.1.2 build 8 with Java 25.0.4.1. This does not certify every feature on 26.x or remove the restrictions above.
Own SQL command work runs on workers; native sale inventory checkpoints remain on the owning entity scheduler.
Two 1.21.11 geographically separated five-minute functional soaks completed 1,192 commands with matching replies
and conserved balances. The second explicitly used two region workers, confirmed in server logs, and recorded
a local JFR profile. Sale checkpointing, restart persistence and clean shutdown also passed. Exact observations,
slow-save/GC outliers and reproduction steps are in [LOAD_TESTING.md](LOAD_TESTING.md).

The workstation release was started on Folia 1.21.11 build 14 with Java 21.0.12, VaultUnlocked 2.20.2, and LuckPerms 5.5.81. It loaded all 21 module states (20 enabled by default). A non-op protocol client was denied all six workstations until individual permissions were granted, then received all six native screens. A native anvil rename consumed one level (five to four) and returned the renamed sword. These checks ran on the loopback-only local fixture; no production server was changed.

Earlier shutdown testing found a runtime-only access bug in repeating-task cancellation. Cancellation was changed to invoke Folia's public `ScheduledTask` interface, and subsequent boot/diagnostic/stop cycles ended cleanly, with only the intentional example-hash-salt configuration warning.

Protocol-level menu checks are not a rendered-client visual or sound review. Deterministic regression tests do not replace hands-on checks of delayed movement cancellation, RTP terrain selection, every workstation recipe/cost edge case, or larger/longer multiplayer fault tests. Those checks remain necessary before the 0.x build should be described as stable 1.0 software. The historical functional soak above is deliberately not a network-capacity claim.
