# Architecture

EssentialsDX keeps commands and inventory menus thin. They validate user input and permissions, then delegate to focused services.

```text
commands · GUIs · listeners
           |
           v
travel · economy · moderation · profiles · user state
           |
           v
PlatformScheduler + RegionProvider + bounded policies
           |
           v
local metadata caches -> coalesced async snapshots -> atomic YAML replace
economy -> optional SQL transactions / durable sale checkpoints
```

`ConfigurationManager` owns the split resources, legacy-layout migration, bundled defaults, atomic admin-GUI writes, and validation. `ModuleManager` publishes a read-only state snapshot and checks per-command switches before execution or tab completion.

`PlatformScheduler` is the execution-context boundary. It supports Paper/Spigot main scheduling, Folia global/region/entity schedulers, Java 21 virtual-thread I/O, one-shot/repeating counters, guarded callbacks after disable, and explicit cancellation handles for repeating managers.

`TeleportCoordinator` owns countdowns, operation replacement, movement cancellation, safety, provider handoff, previous location, lifecycle placement, and completion statistics. TPA is an atomic one-consumer request state machine. RTP resolves a permission-aware world profile, generates bounded candidates, asynchronously loads chunks on Paper, scans only its configured vertical interval on the destination region, then returns to the player scheduler.

Location, moderation, profiles and optional YAML economy repositories are memory-first. They coalesce mutations,
retain verified previous files, force temporary writes and atomically replace YAML where supported. Final-save
admission closes before shutdown snapshots. SQLite/PostgreSQL economy instead uses a bounded connection pool,
ordered account locks and durable transaction IDs; it is not a distributed cache or shared moderation backend.

Punishments are immutable records. Enforcement currently scans the in-memory record map and checks expiration at read time; large-history indexing/retention remains a release gate. IP addresses are never persisted raw by EssentialsDX moderation. Player profiles store only identity/timestamps/playtime/nickname; ephemeral chat, AFK, spy, god, and vanish state is separated in `UserStateService`.

`SellService` separates item pricing from balance providers. YAML/external Vault deposits precede removal; SQL sales
use durable intent, an entity-thread native inventory checkpoint and an idempotent credit. Ambiguous states remain
reviewable instead of automatically replaying inventory actions. `SellMenuController` freezes processing sessions
and returns unpriced contents on close. Read-only help/punishment/history entries never execute commands.

Anti-abuse rate windows keep at most the configured sample count per player and are removed on quit. AFK, announcements, and vanish presentation use one lightweight global timer each—not one repeating task per player—and route player work to entity schedulers.

Optional linkage is isolated. PlaceholderAPI and Vault/VaultUnlocked classes are only reached after dependency detection; the plugin can start without them. The public `RegionProvider` contract is fail-closed and defaults to standalone until a verified adapter registers.
