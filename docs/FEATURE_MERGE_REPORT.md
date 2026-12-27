# Feature merge report

## Legal merge decision

The supplied EssentialsX source identifies itself as GPL-3.0-only. The supplied
zEssentials archive omits its license, but the authoritative repository license is
Creative Commons BY-NC-ND 4.0. That license does not permit distributing adapted
versions. EssentialsDX therefore uses original GPL-3.0-only code and does not copy
or transform zEssentials code.

## Compared source shape

| Signal | EssentialsX | zEssentials | EssentialsDX decision |
|---|---:|---:|---|
| Java source files | 617 | 870 | Smaller service-oriented core |
| Approximate Java lines | 68,778 | 63,077 | Avoid giant user/plugin classes |
| Core command classes | ~140 | Hundreds of nested command classes | Shared guards and focused command groups |
| Conventional unit tests found | 11 | 0 | Pure state-machine and validation tests first |
| Module configuration | Mostly suite/module split with a large core config | Strong per-feature resource layout | Clear `modules/` and `menus/` files |
| Teleport foundation | Central `AsyncTeleport` concept | Feature-rich teleport module and menus | One teleport coordinator and request state machines |

## Major feature choices

### Teleportation, homes, warps, spawn, back

The centralized EssentialsX teleport concept is the stronger backend foundation.
The modular menu/configuration ideas visible in zEssentials provide the stronger
administrator and player experience. EssentialsDX combines those ideas through an
original `TeleportCoordinator`, immutable stored destinations, bounded safety
checks, movement cancellation, modular YAML, and paginated menus.

### TPA

EssentialsDX uses an explicit, atomic request lifecycle (`PENDING`, `ACCEPTED`,
`DENIED`, `CANCELLED`, `EXPIRED`) to prevent double acceptance and stale requests.
Chat actions are clickable and hoverable, with configurable sounds and restrained
small-caps labels.

### RTP

RTP performs pure coordinate selection off-thread, then schedules bounded terrain
checks on the destination region. It never loops without a configured attempt
limit, and its cooldown is stored in memory using monotonic time.

### Messaging and utilities

Expected commands are kept familiar. Player-controlled strings are inserted as
plain text components so they cannot inject MiniMessage tags or click actions.

The modular presentation concept was carried into messages, menus, sounds, and diagnostics. The current help, sell, RTP, punishment, and history experiences use original layouts built around progressive disclosure, explicit labels, empty states, confirmation for destructive work, and the EssentialsDX red/orange/lime/green system. PlaceholderAPI support is a small optional expansion rather than a hard dependency.

### Migration

EssentialsX's documented location serialization is read independently through Bukkit YAML. Migration is preview-first, asynchronous, non-overwriting, repeatable, and leaves the upstream folder untouched. zEssentials data is not transformed because there is no supplied stable migration contract and its license disallows adapting source.

### MultiRegionDX

No public plugin or API named MultiRegionDX could be located, and none was supplied.
EssentialsDX therefore includes a public provider contract, standalone provider,
registration lifecycle, capability checks, and fail-closed diagnostics. It does
not invent method names or claim cross-region transfers work without a real adapter.

## Features intentionally not copied

Novelty weapons, a built-in WorldEdit replacement, Discord bot internals, NMS
version modules, and unrelated vote/scoreboard systems are not part of this server
core. They increase attack surface and maintenance cost without improving the
essential command platform. The current scope instead contains 21 focused modules and 42
packaged, locally documented YAML resources,
including economy, moderation, staff, anti-abuse, onboarding, and network routing.
Public extension points allow separately verified integrations to be added later.
