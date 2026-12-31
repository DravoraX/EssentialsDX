# EssentialsDX

Download the Standalone, Regional and Velocity Vanish jars from the [latest GitHub release](https://github.com/DravoraX/EssentialsDX/releases/latest). The notes below cover earlier builds.

## Trade and Inventory Restore · 0.4.36

Use `/trade` to exchange items with nearby players. Staff can inspect historical inventories with `/invrestore <player>` and ender chests with `/ecrestore <player>`. Read the [configuration and recovery guide](docs/TRADE_AND_RESTORE.md).

## Release 0.4.30

- EssentialsDX-0.4.30.jar for Standalone servers.
- EssentialsDX-0.4.30-Regional.jar for managed MultiRegionDX workers.
- EssentialsDX-Vanish-Proxy-0.4.30.jar for Velocity when Regional Network Vanish is configured.

Install the respective EssentialsDX edition on each Minecraft server. Regional
requires the matching MultiRegionDX worker dependency. Both JARs have 123
canonical commands, and Regional includes every Standalone command label.

The verified release covers the published Standalone server builds in the
requested Minecraft 1.21.11–26.2 range and supported Regional worker
combinations. The release passed the 1,902-case regression, the 48-client
mixed-worker workload and real Minecraft 26.2 menu, RTP and kit checks.

[Version support](docs/VERSION_SUPPORT.md) · [Scale audit](docs/AUDIT_2026-12-18_SCALE.md) ·
[Command and permission inventory](docs/COMMAND_AUDIT_0_4_30.md) ·
Release verification

## Previous release 0.4.25

- EssentialsDX-0.4.25.jar for standalone servers.
- EssentialsDX-0.4.25-Regional.jar for managed MultiRegionDX workers.

Regional kit tiers can now cost XP levels. Upgrading verifies the recorded
XP debit in native player data before settling the new tier in PostgreSQL.
Upgrade all workers before enabling `features.shared-kit-xp`.
[Regional XP kit setup](docs/MULTIREGION.md#shared-xp-kit-upgrades-0425)

## Previous release 0.4.24

- EssentialsDX-0.4.24.jar for standalone servers.
- EssentialsDX-0.4.24-Regional.jar for managed MultiRegionDX workers.

Regional now supports `/kits`, `/kit`, and nearby named `/spectate` on the
same worker. Workers share a kit catalog and each player's balance, cooldowns,
tiers and overflow through PostgreSQL. Shared kits are off by default. Upgrade all workers
and provision matching catalog files before enabling `features.shared-kits`.
[Regional kit and spectator setup](docs/MULTIREGION.md#shared-kits-and-nearby-spectate-0424)

## Previous release 0.4.23

- EssentialsDX-0.4.23.jar for standalone servers.
- EssentialsDX-0.4.23-Regional.jar for managed MultiRegionDX workers.

Regional now supports opt-in `/sell`, `/sell hand` and `/sellall`,
using the existing selection menu and shared PostgreSQL balances. Enable
`features.shared-sales` in `modules/multiregion/config.yml` only after upgrading
all workers together; it defaults to `false`. Credit requires the exact saved
inventory receipt on the origin worker. Unresolved sales block managed transfers.

Staff can inspect bounded `/edx storage` pages and review console-only
cancellation without granting money or items. See the
[Regional sales setup](docs/MULTIREGION.md#shared-sales-0423) and
[recovery procedure](docs/STORAGE_RECOVERY.md#regional-shared-sales-0423).
See the [release verification and coverage limits](docs/RELEASE_GATES.md).

## Previous release 0.4.22

- EssentialsDX-0.4.22.jar for standalone servers.
- EssentialsDX-0.4.22-Regional.jar for managed MultiRegionDX workers.

Standalone sales using the built-in SQL economy, kit delivery, and XP
upgrades now verify a receipt in saved player data before committing.
[Storage and recovery details](docs/STORAGE_RECOVERY.md#0422-saved-inventory-verification)

Chest menus remain the default. Set `gui.style: DIALOG` in `config.yml` to use
native Minecraft button menus where the server supports them. Players can pick
an icon for each saved home. Both builds offer `/settings` and `/stats`.
Regional settings and balances use shared PostgreSQL, and vanilla statistics
reflect the current worker. Regional players can also use shared playtime and
join history, shared spawn editing, and local return travel. The case inbox,
`/maintenance`, chat mutes, account bans, freezes and jail share their state across workers
using the same PostgreSQL database. Staff can delegate approved local commands
with `/sudo`. Regional `/punish` now uses the same configurable menu as
Standalone. Review the reason, evidence and escalation before confirming
an action against a player on your worker. Use `/spectate off` to leave
a native spectator camera in place on Regional. Workers can also opt in to
[shared IP bans](docs/MULTIREGION.md#shared-ip-bans-0416). See the
[menu style guide](docs/VISUAL_STYLE.md#choose-a-menu-style)
and [statistics configuration](docs/CONFIGURATION.md#player-statistics).

Install one variant per server. The regional build supports the API 1.2 baseline
and opt-in API 1.5 network TPA and RTP. Enabling API 1.5 on a live network still
requires testing with the matching worker runtime. See [regional setup](docs/MULTIREGION.md)
and the [release checklist and historical verification](docs/RELEASE_GATES.md).

Preceding checkpoint: EssentialsDX 0.4.2 · Shared regional warps.
Adds opt-in shared PostgreSQL warps, configurable lime/aqua menus with live
cross-worker refresh, reviewed staff edits and atomic saved-warp travel admission.
Same-backend TPA uses local authority and cached topology for region labels.
Passed 1,459 automated tests, 100 scoped standalone native groups, three loading
safeguards, 153 regional groups across Folia/Paper/Purpur 1.21.11 and 24 stopped-
data checks. A first Paper home-confirmation timeout remains unexplained despite
the unchanged-artifact full repeat passing. Cross-backend TPA, other regional
stateful adapters and complete version/load/client acceptance remain open. Read
the [setup](docs/MULTIREGION.md) and [exact verification](docs/DEVELOPMENT_VERIFICATION_2026-11-04_REGIONAL_WARPS.md).

Preceding checkpoint: EssentialsDX 0.4.1 · Shared regional homes.
Adds opt-in shared PostgreSQL homes on workers, the real typed homes provider,
configurable bed/dye menus, reviewed save/delete/rename and cross-region home
travel. Fences, edit receipts and home revisions protect writes and old menus.
Passed 1,442 automated tests, 96 scoped standalone native groups, three negative
loading cases, 39 real regional groups and stopped home/inventory checks. The
first cluster attempt's region-lookup refusal is retained in the report; a quiet
rerun of the unchanged JAR passed. Other regional stateful modules and broader
version/load/client acceptance remain unfinished. Read the
[setup](docs/MULTIREGION.md) and [exact verification](docs/DEVELOPMENT_VERIFICATION_2026-11-04_REGIONAL_HOMES.md).

Preceding checkpoint: EssentialsDX 0.4.0 · Standalone + regional travel preview.
Adds a separate MultiRegionDX worker JAR with configurable lime/aqua region/world
RTP/spawn cards, countdowns, same-backend TPA region labels and shared fenced
PostgreSQL travel records. Fixes packaged JDBC initialization, wither-rose safety,
origin-world retirement and immediate movement cancellation. The coordinated
control-plane hotfix fixes JSONB boundary hashing. Passed 1,428 automated tests,
96 scoped standalone native assertions, three negative loading cases and 24 real
two-worker Folia/Velocity transfer assertions, with saved-inventory checks.
The regional variant is travel/time only; standalone stateful services remain
inactive on workers. Read the [setup/limits](docs/MULTIREGION.md) and
[exact evidence](docs/DEVELOPMENT_VERIFICATION_2026-11-02_MULTIREGION.md).

Preceding checkpoint: EssentialsDX 0.3.5 · Standalone time.
Adds configurable `/day`, `/night` and `/afternoon` with separate permissions and
Folia-global world-clock mutation. Passed 1,389 automated tests including PostgreSQL
and 96 scoped native assertions across the four 1.21.11 platforms. The requested
MultiRegionDX RTP/spawn/TPA integration was not part of that artifact. See its
[original scope and evidence](docs/DEVELOPMENT_VERIFICATION_2026-10-30_TIME.md).

Preceding checkpoint: EssentialsDX 0.3.4 · Audit corrections.
Fixes all seven confirmed findings from the historical
[0.3.3 audit](docs/FULL_AUDIT_2026-10-19.md), plus an additional enchantment API
compatibility bug found during native testing. Passed **1,367 automated tests**
including PostgreSQL, **244 native assertion groups across eight runs** on
Folia/Paper/Purpur/Spigot 1.21.11 with real LuckPerms, and 24/24 stopped-database
checks. See the [exact evidence, preliminary corrections and remaining limits](docs/DEVELOPMENT_VERIFICATION_2026-10-19_AUDIT_CORRECTIONS.md).
This is scoped regression evidence, not a universal bug-free or full
version/load/rendered/audio certificate. The [117-command audit inventory](docs/COMMAND_AUDIT_0_3_3.md)
remains a historical 0.3.3 snapshot.

Preceding checkpoint: EssentialsDX 0.3.3 · Warp consistency.
Bulk imports refresh open warp menus after commit; regular warp completion obeys
current destination access and discovery settings, while privileged deletion can
still manage hidden warps. Passed 1,330 automated tests and 24 native assertion
groups per platform on Folia/Paper/Purpur/Spigot 1.21.11 with real LuckPerms 5.5.87,
plus 24 stopped-database checks. Read the [exact audit](docs/DEVELOPMENT_VERIFICATION_2026-10-19_WARP_CONSISTENCY.md).
This is scoped regression evidence, not full version/load/rendered/audio certification.

Preceding checkpoint: EssentialsDX 0.3.2 · Owner workflows.
Fixes setup saving/feedback, in-game green/red reload confirmation, name-based
maintenance and live configurable warp menus. Passed 1,319 automated tests and
scoped native owner workflows on Folia/Paper/Purpur/Spigot 1.21.11, including
24 stopped-database checks. Read the [owner guide](docs/OWNER_WORKFLOWS_0_3_2.md)
and [exact audit](docs/DEVELOPMENT_VERIFICATION_2026-10-17_OWNER_WORKFLOWS.md).

Preceding checkpoint: EssentialsDX 0.3.1 · Audit fixes + kits.
Fixes the eight debug-audit findings and hardens kit menus, validation and queued
rewards. See its [exact-artifact verification](docs/DEVELOPMENT_VERIFICATION_2026-10-16_AUDIT_FIXES.md).

Preceding visual checkpoint: EssentialsDX 0.3.0 · Lime + Aqua.
All menu families have refreshed colours, small caps, clearer actions and spacious
layouts. Existing servers adopt it through the reviewed owner-setup preset.
Passed 1,288 tests and 204 selected native menu views on all four 1.21.11 platforms;
this does not replace rendered-client/audio review. Read the
[visual guide](docs/VISUAL_STYLE.md) and [exact verification](docs/DEVELOPMENT_VERIFICATION_2026-10-16_VISUAL_REVAMP.md).

Preceding development checkpoint: EssentialsDX 0.2.16.
Hardens shared warps/RTP/TPA selectors against stale, foreign-owner, shortcut and
duplicate clicks; corrects configurable `/tpahere` direction text. Passed 1,277
automated tests and scoped native menu/core checks on all four 1.21.11 platforms.
The preceding unchanged 0.2.15 JAR passed 536 native namespaced command denials
and nickname/privacy/health checks; those results remain separately scoped. The
[117-command/14-GUI coverage inventory](docs/COMMAND_COVERAGE_0_2_15.md) distinguishes
shared gates from unfinished feature acceptance. Read the exact-artifact verification
and upgrade notes before updating; full requested version/feature acceptance is unfinished.
The preceding unchanged 0.2.14 JAR also passed [36 native recovery scenarios](docs/DEVELOPMENT_VERIFICATION_2026-10-15_RECOVERY_MATRIX.md)
across all four platforms, closing the named sale/recovery matrix.
The [release checklist](docs/RELEASE_GATES.md) now separates three local workstreams,
host/client checks and optional integrations; completed evidence remains recorded.

EssentialsDX by DravoraX is an independently written, modular server core targeting
Paper and Folia. The 0.4.4 standalone source combines 121 canonical commands,
30 gated modules (including the default-OFF regional selector), 65 focused YAML
resources plus its plugin descriptor, chest and dialog menus, reviewed configuration
changes with grouped crash recovery, commit-before-confirmation destinations,
SQLite/PostgreSQL economy storage, durable moderation/cases and their outbox,
persistent independent player speeds and an explicit scheduler boundary.

Read the [visual verification](docs/DEVELOPMENT_VERIFICATION_2026-10-16_VISUAL_REVAMP.md),
[travel-selector verification](docs/DEVELOPMENT_VERIFICATION_2026-10-16_TRAVEL_MENUS.md),
[command-coverage checkpoint](docs/DEVELOPMENT_VERIFICATION_2026-10-16_COMMAND_COVERAGE.md),
[version/evidence history](docs/VERSION_SUPPORT.md), [reliability/upgrade guide](docs/RELIABILITY_0_2_9.md),
[case GUI guide](docs/CASE_GUI.md), [release checklist](docs/RELEASE_GATES.md),
[player speeds](docs/PLAYER_SPEEDS.md), [history archiving](docs/HISTORY_ARCHIVING.md),
[cases/diagnostics](docs/CASES_AND_DIAGNOSTICS.md), [RTP/countdowns](docs/RTP_TELEPORT_UPGRADE.md)
and [requirements baseline](docs/FULL_PROMPT_AUDIT_2026-09-15.md).
Spigot fresh-generation RTP remains unresolved; guarded travel requires pregeneration.
This is not a production-certification claim.

The visual system uses lime, aqua and baby blue, with dark teal inventory titles, neutral body text and distinct danger/caution colours. `appearance.yml` enables small caps across authored player messages and menu text, with a switch for conventional body text. Commands, URLs, player names, chat, punishment reasons, and other dynamic values keep their spelling. The same file controls the semantic color palette and global sound volume. Menu labels explicitly suppress inherited item italics. Player-controlled values are inserted into MiniMessage as text components and cannot inject click or hover actions.

## Requirements and support

The new Kits, Signs and outbound Discord modules have their own [release verification record](docs/MODULES_RELEASE.md). See the [documented version matrix](docs/VERSION_SUPPORT.md): adding modules does not imply historical EssentialsX version compatibility.

| Item | Status |
|---|---|
| Minecraft | Prior 0.4.3 builds passed scoped gameplay checks on 1.21.11. Paper/Folia 26.2 checks covered startup, console time and reload. Complete 1.21.11–26.2 gameplay coverage is open. |
| Java | 21 for 1.21.11; 25 for tested 26.x builds |
| Paper / Folia | Primary targets; explicit Folia restrictions remain in [FOLIA.md](docs/FOLIA.md) |
| Spigot / CraftBukkit | 0.3.3 Spigot 1.21.11 owner/setup/reload/warp/maintenance, real LuckPerms completion and kit/sale checks passed. Earlier travel/RTP evidence remains separately scoped. Fresh generation, standalone CraftBukkit and full matrix not certified |
| Purpur | 0.3.3 1.21.11 owner/setup/reload/warp/maintenance, real LuckPerms completion and kit/sale checks passed. Earlier travel/RTP/IP/reward evidence remains separately scoped; full matrix not certified |
| Vault or VaultUnlocked | Optional; external providers are preferred in `AUTO` mode |
| PlaceholderAPI | Optional; six read-only placeholders plus nickname expansion |
| Velocity / BungeeCord | `/server` and proxy-mode `/hub` through the compatible plugin-message channel |
| MultiRegionDX | Use the regional JAR for managed Paper/Folia/Purpur workers. Baseline compatibility requires private API 1.2. Optional network travel requires API 1.5 and exact-runtime acceptance. See [setup and limits](docs/MULTIREGION.md). |

## Install

1. Stop the server, back up the full EssentialsDX data folder and native world/player data together, and resolve conflicts with plugins that own the same commands. Read the [storage upgrade warning](docs/STORAGE_RECOVERY.md#migrate-existing-yaml-balances) before replacing an older build. Third-party home/warp API consumers must migrate unsupported synchronous Player setters to the new asynchronous methods; see [API.md](docs/API.md).
2. Replace any older EssentialsDX JAR in `plugins/` with the matching packaged variant linked above. For managed workers, follow the [regional setup guide](docs/MULTIREGION.md) and use `/edx` for worker status. Steps 4–6 below describe standalone setup.
3. Start with the Java version required by your server build.
4. Run `/edx doctor`, then `/edx setup` for reviewed owner setup or `/edx admin` for module switches.
5. Edit the module files, open `/edx reload`, review the menu, then click green Apply or red Cancel. Console uses `/edx reload preview`, then `/edx reload confirm`. Invalid files leave the current snapshot running. Startup-only changes wait for restart. See [owner workflows](docs/OWNER_WORKFLOWS_0_3_2.md).
6. Grant the desired individual command permissions in LuckPerms. **Non-op players receive no EssentialsDX commands by default**, including `/help` and `/edx`; see the [permissions guide](docs/PERMISSIONS.md).

Do not use Bukkit `/reload` for installation or removal. EssentialsDX’s own reload command only refreshes safe, documented configuration snapshots.

## Modules

Every module has `modules/<feature>/config.yml`, an `enabled` switch, and per-command switches where commands exist.

| Area | Modules and behavior |
|---|---|
| Travel | Teleport, homes, warps, spawn, RTP, hub, and proxy network routing |
| Communication | Messaging, staff chat/social spy/command spy, and announcements |
| Players | Utilities, item tools, portable workstations, profiles/playtime, player statistics, nicknames, AFK, and join/quit onboarding |
| Administration | Economy, moderation/punishment history, vanish, staff tools, anti-abuse, maintenance and IP bans |
| New modules | [Kits](docs/KITS.md): copy editor, previews, tier upgrades and durable overflow; [Signs](docs/SIGNS.md): protected action buttons; [Discord](docs/DISCORD.md): optional outbound webhooks |

Homes, warps, per-dimension RTP, TPA, punishment selection and history, first-join welcome, visual help, and `/edx admin` use the global menu style or a per-screen override. Selection-based selling uses a configurable chest layout to accept items. Every packaged YAML begins with an EssentialsDX banner and explains its settings, examples, placeholders, valid choices, and important safety behavior. Legacy flat configuration files are copied into the new folder structure on first upgrade and are left untouched as recovery sources.

## Command groups

| Group | Commands |
|---|---|
| Destinations | `/home`, `/sethome`, `/delhome`, `/homes`, `/warp`, `/setwarp`, `/delwarp`, `/warps`, `/spawn`, `/setspawn`, `/firstspawn`, `/setfirstspawn`, `/back`, `/rtp`, `/top`, `/jump`, `/hub`, `/server` |
| Requests/messages | `/tpa`, `/tpahere`, `/tpaccept`, `/tpdeny`, `/tpcancel`, `/tpaauto`, `/msg`, `/reply`, `/ignore` |
| Economy | `/balance` (`/bal`, `/money`), `/pay`, `/eco`, `/baltop`, `/sell`, `/sellall` |
| Items | `/give`, `/item`, `/more`, `/hat`, `/repair`, `/enchant`, `/unenchant`, `/itemname`, `/rename`, `/lore`, `/book`, `/skull` |
| Kits | `/kits`, `/kit <name>`, `/kit preview <name>`, `/kit claim`, `/kit upgrade <name>`, `/kit save <name>`, `/kit edit <name> [tier]`, `/kit review <uuid>` |
| Workstations | `/workbench` (`/craft`, `/craftingtable`), `/anvil`, `/grindstone`, `/smithingtable` (`/smithing`), `/loom`, `/enchantingtable` (`/enchanttable`) |
| Moderation | `/report`, `/cases`, `/punish`, `/kick`, `/ban`, `/tempban`, `/unban`, `/banip`, `/unbanip`, `/mute`, `/tempmute`, `/unmute`, `/warn`, `/warnings`, `/history`, `/clearhistory`, `/freeze`, `/unfreeze`, `/jail`, `/unjail`, `/maintenance` |
| Staff | `/staffchat`, `/socialspy`, `/commandspy`, `/sudo`, `/spectate`, `/inspect`, `/invsee`, `/enderchest`, `/vanish` |
| Player | `/seen`, `/lastseen`, `/firstjoin`, `/playtime`, `/stats`, `/list`, `/help`, `/motd`, `/rules`, `/afk`, `/nick`, `/realname`, `/namecolor`, `/glow`, `/ping`, `/near`, `/whois` |
| Utility | `/heal`, `/feed`, `/fly`, `/god`, `/speed`, `/walkspeed`, `/flyspeed`, `/clear`/`/clearinventory`, `/suicide`, `/gmc`, `/gms`, `/gma`, `/gmsp`, `/restart` |
| Core | `/edx help`, `/edx admin`, `/edx setup`, `/edx storage`, `/edx info`, `/edx doctor`, `/edx permissions check`, `/edx performance` (or `/essentials debug`), `/edx modules`, `/edx reload`, `/edx integrations`, `/edx regions`, `/edx migrate essentialsx [confirm]` |

The exact aliases, descriptions, and permission defaults are authoritative in [`plugin.yml`](src/main/resources/plugin.yml). The normal convention is `essentialsdx.command.<command>`.

Additional aliases: `/essentialsdx` = `/edx` = `/essentials`; `/msg` = `/tell` = `/whisper` = `/pm`; `/reply` = `/r`; `/staffchat` = `/sc`; `/enderchest` = `/ec`; `/vanish` = `/v`; `/clearinventory` = `/ci` = `/clear`. `/rename` shares `/itemname` behavior and permission. Workstation aliases appear in the table above; `/enchant` remains the separate held-item enchantment command.

The Bukkit `essentialsdx.command.*` parent grants base commands **including moderation and restart**, but explicitly excludes protected history archiving. Assign it only to trusted administrators; grant individual nodes to regular players. Extra capabilities such as `.others`, archive actions and `.unsafe` remain separate nodes.

Portable stations use real Minecraft menus and server-owned recipes, inputs, XP/lapis costs, and item returns, not simulated chest crafting. Configure each station, its gradient title, and blocked worlds in `modules/workstations/config.yml`. Workbench moved out of the utility module: transfer any old `commands.workbench: false` policy to this new file when upgrading. Native menu textures and slot geometry belong to the Minecraft client; custom textures need a resource pack.

## Economy and integrations

`modules/economy/config.yml` supports `AUTO` and `BUILTIN`. `AUTO` uses a registered Vault/VaultUnlocked provider when present. Otherwise EssentialsDX publishes its built-in economy through the classic Vault contract retained by VaultUnlocked, so compatible shop and permission plugins can consume it. `storage.yml` selects single-server `SQLITE` (new default), shared `POSTGRESQL`, or legacy `YAML` compatibility migration into `<storage.economy-file>.sqlite`. SQL uses exact decimals and durable transaction IDs. Kits and moderation/cases use separate local SQLite ledgers; profiles and locations remain local YAML. Read [storage and recovery](docs/STORAGE_RECOVERY.md) before upgrading. Retained YAML is not a live balance/history file; do not downgrade to YAML-only builds. Classic Vault calls remain synchronous even when a third-party caller uses SQL-backed balances.

Item pricing is deliberately separate because Vault does not define a shop-price API. `sell-prices.yml` owns explicit material values, while `selling.price-source` chooses `ESSENTIALSDX` or `DISABLED`. `/sell` opens a double chest where you can click or shift-click stacks to add them, then close the chest or use its bottom-right button to sell. `/sell hand` sells the held stack directly, and `/sellall` has its own configuration switch. External-provider sales are not crash-atomic. SQL sales record intent, checkpoint a receipt with the native inventory on its owning thread, then credit once. A matching reconnect receipt can reconcile a pending checkpoint; ambiguous outcomes retain exact item data for review and are never blindly retried. Unpriced/custom items are not sold. Items stay in the native inventory until the sale processes.

PlaceholderAPI exposes `%essentialsdx_homes%`, `%essentialsdx_home_limit_default%`, `%essentialsdx_region_provider%`, `%essentialsdx_version%`, `%essentialsdx_vanished%`, and `%essentialsdx_afk%`.

## Moderation and safety

`modules/moderation/policy.yml` controls action permissions, staff-role power, maximum durations, evidence requirements, appeal references, and per-offence escalation. A GUI escalation always requires a final review. Punishments/revocations commit before success and retain original facts plus actor UUID/date/reason. `/report` and `/cases` add a private audited case desk, configured in `modules/moderation/cases.yml`. `/edx permissions check` explains access; `/edx doctor rtp <destination>` points to exact settings; `/edx doctor report` prints privacy-safe counters locally. See the [complete permissions guide](docs/PERMISSIONS.md). Local maintenance/IP policies have their own audited database and are not yet integrated into the case/history GUI.

Every punishment stores the staff/player identities, type, reason, duration, creation and expiration timestamps, salted IP hash where available, evidence/notes, active state, and revocation audit. `/punish <player>` is a configurable category → exact violation → explicit confirmation flow with separate chat, ban, blacklist, and Admin+ sections. The preset library includes chat flooding, harassment, discrimination, cheating variants, griefing, scamming, bug abuse, exploit distribution, evasion, infrastructure attacks, botting, staff abuse, and privacy abuse. `/history` and `/warnings` use a spacious paginated record GUI for players and a complete text audit for console.

Anti-abuse uses bounded rolling windows for command, chat, TPA, and message rates; repeat and advertising detection; login-grace protection; blocked crash/admin command prefixes; hidden namespaced tab entries; staff command auditing; and per-player cleanup on quit. The configuration explains every window with concrete examples. Packet inspection itself requires a protocol adapter and is not falsely claimed without one.

## Documentation

See the [complete command reference](docs/COMMANDS.md), [case/diagnostics walkthrough](docs/CASES_AND_DIAGNOSTICS.md), [configuration reference](docs/CONFIGURATION.md), [permissions and LuckPerms setup](docs/PERMISSIONS.md), [storage recovery](docs/STORAGE_RECOVERY.md), [repeatable runtime tests](docs/LOAD_TESTING.md), [architecture](docs/ARCHITECTURE.md), [Folia design](docs/FOLIA.md), [developer API](docs/API.md), [migration guide](docs/MIGRATION.md), and [engineering report](docs/ENGINEERING_REPORT.md).

## Build

Use JDK 21. The main build requires the owner-supplied MultiRegionDX API 1.5 compile dependency, and the legacy linkage test also needs API 1.2. Place the SDK files at the paths in the [SDK setup](libs/README.md) before running Gradle.

```powershell
.\gradlew.bat clean test verifyObfuscatedJar verifyRegionalJar
```

If OneDrive holds generated class directories open, use an external build directory:

```powershell
.\gradlew.bat test verifyObfuscatedJar verifyRegionalJar -PessentialsdxBuildDir=C:\path\to\temporary-build
```

If Gradle instead reports that a source input is not a regular file, copy the project sources and build files to a local non-synced build folder and build there. An external output directory alone does not avoid OneDrive source-file hydration/snapshot problems. Keep the reviewed source authoritative and verify the copied files match before packaging.

## License and provenance

An optional [private obfuscated build](docs/OBFUSCATION.md) renames internal bytecode without changing the normal build or licence. It is a reverse-engineering deterrent, not a PIN lock, AI refusal mechanism or authorization to distribute a closed-source derivative.

EssentialsDX is GPL-3.0-only. EssentialsX (GPL-3.0-only) and zEssentials (CC BY-NC-ND 4.0) were researched for behavior and project organization. No zEssentials source was copied or adapted because its no-derivatives license does not permit distributing an adapted work. See [LICENSE](LICENSE), [NOTICE](NOTICE), [third-party notices](THIRD_PARTY_NOTICES.md), and the [feature merge report](docs/FEATURE_MERGE_REPORT.md).

### Personal preferences

Use `/settings` on either build. The Settings module lets players control
public chat reception, optional announcements, payment alerts, incoming payments,
private messages, teleport requests, and EssentialsDX sounds and action bars.
Preferences are saved per player and survive restart. Blocking incoming payments
covers EssentialsDX `/pay`, including supported offline recipients.

The owner controls which options are active in `modules/settings/config.yml`.
Natural hostile-spawn suppression is an opt-in shared-world rule. It applies
only when all participating players near the spawn opted out, and on Folia
only where the spawn's region owns the complete search area. The sidebar uses
Bukkit's scoreboard on supported servers and is unavailable on Folia.
