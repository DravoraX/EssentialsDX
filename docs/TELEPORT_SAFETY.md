# Teleport safety and home recovery

This development change replaces integer-only floor/passability checks with collision-shape checks. It is automated-test coverage, not a completed native-server certification.

## Owner settings

Keep `safety-checks: true` in `modules/teleport/config.yml`. This tests the player's standing footprint and headroom, support, world border, fluids and configured-in-code hazards. Slabs, stairs, carpet and snow use collision height rather than rounding the saved feet position to a whole block. Open doors are checked by their actual shape. Campfires are conservatively rejected even when unlit; portals, lava, magma, cactus, fire, berry bushes and powder snow are unsafe destinations.

Home recovery is configured separately in `modules/homes/config.yml`:

```yaml
safe-recovery:
  enabled: true
  horizontal-radius: 2
  vertical-radius: 2
  maximum-checks: 64
```

The original position is tried first. If obstructed, recovery tests nearby surface heights in that column, then other columns in nearest-horizontal-first order. It is a bounded search, not an exhaustive nearest-point solver: each column supplies at most 16 height candidates, selected from its central block shapes. A radius of two covers at most 25 columns. The maximum allowed radius is four (81 columns), with at most 128 full collision checks across the search. Radius zero permits vertical correction only; `enabled: false` makes homes exact-only. Invalid limits are rejected without publishing or saving the candidate configuration.

Recovery changes only this teleport's arrival point. It never updates the stored home, changes the home name or consumes another home slot. Yaw and pitch are preserved. `/back` still records the departure point. Only home teleports recover; warps, spawn, back and other destinations are not silently relocated by this policy. Set a new home explicitly if you want to permanently move it.

Disabling `safety-checks` also disables recovery and permits obstructed arrivals. Do not disable it to work around an ownership error. With safety enabled, unavailable ownership or exhausted candidates produces failure without movement.

## Scheduling and cost boundaries

### Movement and PvP protection (September 2026 development update)

`modules/teleport/config.yml` now compares movement to the actual departure position,
including during RTP search and local destination validation. The defaults allow 0.10 blocks
of horizontal drift and 0.10 blocks vertically. Walking/jumping beyond those tolerances
cancels; looking around does not. Crossing a block boundary by less than the tolerance also
does not cancel. `essentialsdx.teleport.move.bypass` skips this check; it still defaults to OP.

```yaml
combat:
  enabled: true
  tag-seconds: 15
  blocked-reasons: [home, warp, spawn, back, tpa, tpahere, rtp, hub, top, jump]
```

Uncancelled positive player-attributed damage tags both participants, including projectile
shooters. Environmental, self, zero and cancelled damage do not tag. Requests and final
entity-side checks reject protected travel while tagged; new combat cancels pending work.
`essentialsdx.teleport.combat.bypass` defaults to **false**, including OP. It is independent
of delay/movement bypass and does not grant a command. Remove reason IDs from the list to
allow selected travel; `[]` permits every reason. Join lifecycle placement uses separate
reason IDs. Tags are session-only and cleared on quit, so this is not an anti-combat-logout
system. A native teleport already dispatched cannot be reversed by cancellation.

The attacker callback uses the entity scheduler; it does not read another region's player
permissions or location from the victim's event. Attribution uses Bukkit's documented
[`DamageSource.getCausingEntity`](https://hub.spigotmc.org/javadocs/bukkit/org/bukkit/damage/DamageSource.html#getCausingEntity()),
and scheduling follows [Paper's Folia guidance](https://docs.papermc.io/paper/dev/folia-support/).
Cross-region event ordering still needs live multiplayer validation.

RTP world cards start searching immediately. With `world-selection-menu: false`, `/rtp`
uses `default-destination`; `/rtp <destination>` always starts directly. Old two-argument
commands ending in `confirm` remain accepted. Existing customized card lore is preserved
on upgrade: owners can change old "Click to review" text to "Click to start search" themselves.

RTP distances are checked at actual block centres around the captured world-border centre.
The search remains inside an inscribed circle with a 16-block border margin. A border too
small for the configured minimum rejects the request before chunk loading. Enlarge the
border or reduce that destination's minimum; it is never silently reduced by the plugin.
Both radii must be valid and the maximum must be strictly larger. RTP discovery of fractional
terrain surfaces and global search admission/timeouts remain open audit work.

### Existing collision and chunk scheduling

Player dimensions are captured on the owning entity thread. The check reserves standing headroom even if the player is crouching or gliding, and rechecks size before movement. Oversized/invalid dimensions fail closed rather than allocating an unbounded search. This is conservative collision checking, not support for every custom entity-shape plugin.

The destination footprint and a two-block collision-context margin are preloaded: normally one to four chunks, hard-capped at nine for supported dimensions. Paper/Folia use asynchronous chunk loading. Spigot lacks that API, so its existing fallback loads on the main thread; this implementation does **not** promise asynchronous chunk loading on Spigot.

Before any block or height-map read, every required chunk must be loaded and owned by the current region. No foreign-region block reads or synchronous neighbour loads are used as a fallback. Missing Folia ownership APIs fail closed and log once. Each home-recovery column has a separate region callback. RTP checks at most 16 candidate heights per callback, yielding between slices and rechecking cancellation/ownership before continuing. No repeating scan task or persistent terrain cache is added. These are work limits, not measured timing or server-capacity claims.

The ownership adapter follows Folia's documented chunk-coordinate API, [`Server.isOwnedByCurrentRegion(World, int, int)`](https://jd.papermc.io/folia/1.21.11/org/bukkit/Server.html#isOwnedByCurrentRegion(org.bukkit.World,int,int)). Collision boxes are translated from block-local coordinates, matching the inspected primary implementations of [CraftBlock](https://github.com/PaperMC/Paper/blob/main/paper-server/src/main/java/org/bukkit/craftbukkit/block/CraftBlock.java) and [CraftVoxelShape](https://github.com/PaperMC/Paper/blob/main/paper-server/src/main/java/org/bukkit/craftbukkit/util/CraftVoxelShape.java).

## What still requires live verification

Collision validation and asynchronous movement are not atomic: players, pistons, fluids, world borders or other plugins can change terrain after validation. This is not a guarantee against every possible unsafe arrival. It does not scan entities, predict future physics or enforce third-party region-protection rules.

Before production use, test this exact JAR on disposable Paper and Folia servers: negative-coordinate chunk boundaries; separate active Folia regions; bottom/top/waterlogged slabs; all stair/door orientations; fences, walls and moving pistons; scaled/crouched/gliding players; world unload; disconnect and shutdown during loads; permission revocation; recovery exhaustion; and repeated RTP requests through tall solid columns. Inspect logs and profile with representative simultaneous users. Native collision extraction, region merging, rendered menus and sustained load are still unverified for this development checkpoint.
