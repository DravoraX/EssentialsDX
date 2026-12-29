# Complete command reference

Based on the current `src/main/resources/plugin.yml`: **120 canonical labels**, plus aliases. All EssentialsDX commands require their listed permission for non-operators. Disabled modules and extra capability checks still apply; see [all permissions](PERMISSIONS.md), particularly `.others`, punishment actions and role limits. Dedicated persistent speeds are added in 0.2.7; maintenance/IP policies and trusted kit command rewards in 0.2.9. Older JARs do not include these additions.

This catalogue describes the standalone JAR. The separate regional preview
declares 20 commands: `/edx`, `/day`, `/night`, `/afternoon`, `/rtp`, `/spawn`,
`/tpa`, `/tpahere`, `/tpaccept`, `/tpdeny`, `/tpcancel`, `/home`, `/homes`,
`/sethome`, `/delhome`, `/renamehome`, `/warp`, `/warps`, `/setwarp` and `/delwarp`.
Shared homes and warps require their explicit feature flags. Regional warp edits
open save/delete confirmations; other standalone stateful modules are inactive on workers.
See [regional commands, setup and limits](MULTIREGION.md).

New workflows:

- `/day [world]`, `/night [world]`, `/afternoon [world]` — change the world's clock using the configurable `modules/time/config.yml` presets. Console must name a world; players targeting another world also need `essentialsdx.time.worlds`. These do not synchronize different MultiRegionDX backends' clocks.
- `/report <player> <reason>` — submit a report for staff review. The default is three per rolling minute. Requires `essentialsdx.command.report`.
- `/reports`, `/cases`, `/cases gui [page] [open|closed|all]` — open the staff inbox or filter case history. Requires `essentialsdx.command.cases`. Visiting a subject also requires `essentialsdx.cases.teleport`.
- `/cases list [page]`, `/cases view <UUID>`, `/cases audit <UUID>` — explicit chat/console case desk; same read permission. Chat audit shows the latest twenty; the GUI reaches all events.
- `/cases assign <UUID> [staff-UUID]`, `/cases note|evidence|appeal|close|reopen <UUID> <text>` — audited edits; additionally requires `essentialsdx.cases.manage`. Omit the assignee to assign yourself. Closing/reopening requires an audit reason.
- `/edx permissions check <online-player> <command> [self|others]` — read-only permission/module explanation.
- `/edx doctor rtp <destination>` — metadata-only RTP diagnosis with configuration keys; does not generate chunks.
- `/edx doctor report` — privacy-safe counters printed locally, never automatically uploaded.

See the [case/diagnostics walkthrough](CASES_AND_DIAGNOSTICS.md) and `modules/moderation/cases.yml` for the workflow and limits. Evidence links are stored as text, never fetched.

Replace angle-bracket placeholders with values; brackets mean optional arguments. Aliases have exactly the canonical command's permissions. Server-native or other plugins' similarly named commands are outside EssentialsDX's permission policy.

| Command / aliases | Usage | Base permission | Purpose |
|---|---|---|---|
| `/maintenance` | `/maintenance [status\|on\|off] [reason]`, `/maintenance allow\|remove <IGN\|UUID>` | `essentialsdx.command.maintenance` | Durable login policy; allow your name before enabling from in game. UUIDs remain optional. OP alone is not a login bypass. |
| `/banip` | `/banip <online-player> <duration\|permanent> <reason>` | `essentialsdx.command.banip` | Also requires `essentialsdx.punish.action.ip_ban` and role limits; stores a private HMAC, not a raw IP field. Shared-IP warning applies. |
| `/unbanip` | `/unbanip <ban-reference-UUID> <audit-reason>` | `essentialsdx.command.unbanip` | Revokes the IP policy without deleting its original record or audit. |
| `/announcement` | `/announcement <title> [\| subtitle]` | `essentialsdx.command.announcement` | Staff title broadcast; the separator supports multiword titles/subtitles. Module must be enabled. |
| `/countdown` | `/countdown [seconds\|cancel]` | `essentialsdx.command.countdown` | Configurable presentation-only title countdown from N to 0, with audience and sound controls. |
| `/kit` | `/kit [name\|claim\|preview <name>\|create <name>\|upgrade <name>\|save <name>\|edit <name> [tier]\|review <uuid>]` | `essentialsdx.command.kit` | Reviewed claims, previews, private overflow and trusted-owner editor. `create` refuses existing names; `save` reviews replacements. Additional action/per-kit permissions required. |
| `/kits` | `/kits` | `essentialsdx.command.kit` | Open the configurable paginated kit collection. |
| `/essentialsdx`, `/edx`, `/essentials` | `/essentialsdx [help\|admin\|setup\|storage\|info\|doctor\|permissions\|performance\|modules\|reload\|integrations\|regions\|migrate]` | `essentialsdx.command.essentialsdx` | EssentialsDX administration and diagnostics. |
| `/home` | `/home [name]` | `essentialsdx.command.home` | Open your dashboard or travel to a saved home. Use `/home edit <name>` for home options and `/home icon <name> [item]` to search for an icon with `essentialsdx.homes.icon`. Set, delete, remove and rename subcommands require their corresponding command permissions. |
| `/sethome` | `/sethome [name]` | `essentialsdx.command.sethome` | Set a home at your current location. |
| `/delhome` | `/delhome <name>` | `essentialsdx.command.delhome` | Delete one of your homes. |
| `/homes` | `/homes` | `essentialsdx.command.home` | Open or list your homes. |
| `/renamehome` | `/renamehome <old> <new>` | `essentialsdx.command.renamehome` | Review a rename without changing the saved position. The standalone confirmation dashboard also requires `essentialsdx.command.home`; regional action confirmations use their own action node. |
| `/warp` | `/warp [name]` | `essentialsdx.command.warp` | Teleport to a server warp. |
| `/setwarp` | `/setwarp <name>` | `essentialsdx.command.setwarp` | Create or update a server warp. |
| `/delwarp` | `/delwarp <name>` | `essentialsdx.command.delwarp` | Delete a server warp. |
| `/warps` | `/warps` | `essentialsdx.command.warp` | Open or list server warps. |
| `/spawn` | `/spawn` | `essentialsdx.command.spawn` | Teleport to spawn. |
| `/setspawn` | `/setspawn` | `essentialsdx.command.setspawn` | Set the server spawn. |
| `/firstspawn` | `/firstspawn` | `essentialsdx.command.firstspawn` | Teleport to the first-join spawn. |
| `/setfirstspawn` | `/setfirstspawn` | `essentialsdx.command.setfirstspawn` | Set the first-join spawn. |
| `/tpa` | `/tpa <player>` | `essentialsdx.command.tpa` | Request to teleport to another player. |
| `/tpahere` | `/tpahere <player>` | `essentialsdx.command.tpa` | Request that another player teleport to you. |
| `/tpaccept` | `/tpaccept [player]` | `essentialsdx.command.tpa` | Accept a pending teleport request. |
| `/tpdeny` | `/tpdeny [player]` | `essentialsdx.command.tpa` | Deny a pending teleport request. |
| `/tpcancel` | `/tpcancel` | `essentialsdx.command.tpa` | Cancel your outgoing teleport request or countdown. |
| `/tpaauto` | `/tpaauto [on\|off\|status]` | `essentialsdx.command.tpaauto` + `essentialsdx.command.tpa` | Opt into incoming `/tpa` acceptance until disconnect; `/tpahere` remains manual. |
| `/rtp` | `/rtp [destination]` | `essentialsdx.command.rtp` | Open the world selector, or start a named destination search directly. The old `confirm` suffix is still accepted for existing links. |
| `/back` | `/back` | `essentialsdx.command.back` | Return to your previous location. |
| `/msg`, `/tell`, `/whisper`, `/pm` | `/msg <player> <message>` | `essentialsdx.command.msg` | Send a private message. |
| `/reply`, `/r` | `/reply <message>` | `essentialsdx.command.msg` | Reply to your last private conversation. |
| `/ignore` | `/ignore <player>` | `essentialsdx.command.ignore` | Toggle private-message blocking for a player. |
| `/balance`, `/bal`, `/money` | `/balance` | `essentialsdx.command.balance` | View your own or another player's balance. |
| `/pay` | `/pay <player> <amount>` | `essentialsdx.command.pay` | Safely pay another player. |
| `/eco` | `/eco <give\|take\|set> <player> <amount>` | `essentialsdx.command.eco` | Administer economy balances. |
| `/baltop` | `/baltop [chat]` | `essentialsdx.command.baltop` | Configurable paginated leaderboard; `chat`, disabled GUI, and console use chat. External providers may not expose rankings. |
| `/sell` | `/sell [hand]` | `essentialsdx.command.sell` | Open the sell menu or sell the held item using configured prices. |
| `/sellall` | `/sellall` | `essentialsdx.command.sellall` | Sell all configured items in your inventory. |
| `/give` | `/give` | `essentialsdx.command.give` | Give a bounded quantity of an item to a player. |
| `/item` | `/item` | `essentialsdx.command.item` | Give yourself a bounded quantity of an item. |
| `/more` | `/more` | `essentialsdx.command.more` | Fill or resize the held stack. |
| `/hat` | `/hat` | `essentialsdx.command.hat` | Wear the held item as a hat. |
| `/repair` | `/repair` | `essentialsdx.command.repair` | Repair the held item or inventory. |
| `/enchant` | `/enchant` | `essentialsdx.command.enchant` | Apply a safe enchantment to the held item. |
| `/unenchant` | `/unenchant` | `essentialsdx.command.unenchant` | Remove enchantments from the held item. |
| `/itemname` | `/itemname` | `essentialsdx.command.itemname` | Rename the held item. |
| `/rename` | `/rename` | `essentialsdx.command.itemname` | Rename the held item. |
| `/lore` | `/lore` | `essentialsdx.command.lore` | Edit lore on the held item. |
| `/book` | `/book` | `essentialsdx.command.book` | Edit book metadata and signing state. |
| `/skull` | `/skull` | `essentialsdx.command.skull` | Create a player head. |
| `/punish` | `/punish <player>` | `essentialsdx.command.punish` | Open the configurable punishment workflow. |
| `/kick` | `/kick` | `essentialsdx.command.kick` | Remove a player and record the action. |
| `/ban` | `/ban` | `essentialsdx.command.ban` | Permanently ban a player. |
| `/tempban` | `/tempban` | `essentialsdx.command.tempban` | Temporarily ban a player. |
| `/unban` | `/unban` | `essentialsdx.command.unban` | Revoke active bans. |
| `/mute` | `/mute` | `essentialsdx.command.mute` | Permanently mute a player. |
| `/tempmute` | `/tempmute` | `essentialsdx.command.tempmute` | Temporarily mute a player. |
| `/unmute` | `/unmute` | `essentialsdx.command.unmute` | Revoke active mutes. |
| `/warn` | `/warn` | `essentialsdx.command.warn` | Warn a player and store the record. |
| `/warnings` | `/warnings` | `essentialsdx.command.warnings` | Show a player's warnings. |
| `/history` | `/history` | `essentialsdx.command.history` | Show a player's moderation history. |
| `/clearhistory` | `/clearhistory <player> <audit reason>` then `/clearhistory <player> confirm <token>` | `essentialsdx.command.clearhistory` + `essentialsdx.punish.action.archive` | Archive inactive records after review; preserves all audit/enforcement/escalation data. |
| `/freeze` | `/freeze` | `essentialsdx.command.freeze` | Freeze a player in place. |
| `/unfreeze` | `/unfreeze` | `essentialsdx.command.freeze` | Revoke a player's active freeze. |
| `/jail` | `/jail` | `essentialsdx.command.jail` | Jail a player in place. |
| `/unjail` | `/unjail` | `essentialsdx.command.jail` | Revoke a player's active jail. |
| `/socialspy` | `/socialspy` | `essentialsdx.command.socialspy` | Toggle private-message observation. |
| `/commandspy` | `/commandspy` | `essentialsdx.command.commandspy` | Toggle staff command observation. |
| `/staffchat`, `/sc` | `/staffchat` | `essentialsdx.command.staffchat` | Toggle staff chat or send one staff message. |
| `/sudo` | `/sudo` | `essentialsdx.command.sudo` | Run a protected command as an online player. |
| `/spectate` | `/spectate <player\|off>` | `essentialsdx.command.spectate` | Spectate a player; off/no arguments ends the session and restores its previous mode. Cross-player attachment remains unavailable on Folia. |
| `/inspect` | `/inspect` | `essentialsdx.command.inspect` | Inspect an online player's status. |
| `/seen` | `/seen` | `essentialsdx.command.seen` | Show when a known player was last online. |
| `/lastseen` | `/lastseen` | `essentialsdx.command.lastseen` | Show when a known player was last online. |
| `/firstjoin` | `/firstjoin` | `essentialsdx.command.firstjoin` | Show when a known player first joined. |
| `/playtime` | `/playtime` | `essentialsdx.command.playtime` | Show recorded playtime. |
| `/settings` | `/settings` | `essentialsdx.command.settings` | Open your saved chat, notification, privacy, world, visual, and sidebar preferences. |
| `/stats` | `/stats [player]` | `essentialsdx.command.stats` | Show your stats on a standalone server. A visible online target requires `essentialsdx.command.stats.others`. Showing their balance requires `essentialsdx.command.balance.others`. Edit the fields in `modules/stats/config.yml`. |
| `/list` | `/list` | `essentialsdx.command.list` | List visible online players. |
| `/help` | `/help [topic]` | `essentialsdx.command.help` (all players by default) | Read the configurable player guide. |
| `/admin help` | `/admin help [topic]` | `essentialsdx.admin.help` (operators by default) | Browse the administrative topics or type `/admin help all-commands` for the command index. |
| `/motd` | `/motd` | `essentialsdx.command.motd` | Show the configured server message. |
| `/nick` | `/nick` | `essentialsdx.command.nick` | Set or reset a nickname. |
| `/realname` | `/realname` | `essentialsdx.command.realname` | Find the account behind an online nickname. |
| `/namecolor` | `/namecolor <named-color\|#rrggbb\|reset>` | `essentialsdx.command.namecolor` | Apply a real named or six-digit hex colour; RGB requires the nickname config switch. |
| `/glow` | `/glow` | `essentialsdx.command.glow` | Toggle the glowing outline. |
| `/afk` | `/afk` | `essentialsdx.command.afk` | Toggle your AFK state. |
| `/hub` | `/hub` | `essentialsdx.command.hub` | Travel to the configured hub destination. |
| `/server` | `/server <server>` | `essentialsdx.command.server` | Connect to an allowed proxy backend. |
| `/heal` | `/heal [player]` | `essentialsdx.command.heal` | Restore health and clear harmful effects. |
| `/feed` | `/feed [player]` | `essentialsdx.command.feed` | Restore hunger and saturation. |
| `/fly` | `/fly [player]` | `essentialsdx.command.fly` | Toggle flight. |
| `/god` | `/god [player]` | `essentialsdx.command.god` | Toggle damage immunity. |
| `/speed` | `/speed <1-10\|reset> [player]` | `essentialsdx.command.speed` | Persist flight speed if flying, otherwise walking. |
| `/walkspeed` | `/walkspeed <1-10\|reset> [player]` | `essentialsdx.command.walkspeed` | Persist walking speed independently. |
| `/flyspeed` | `/flyspeed <1-10\|reset> [player]` | `essentialsdx.command.flyspeed` | Persist flight speed without granting flight. |
| `/workbench`, `/craft`, `/craftingtable` | `/workbench` | `essentialsdx.command.workbench` | Open a crafting table. |
| `/anvil` | `/anvil` | `essentialsdx.command.anvil` | Open a portable anvil with normal repair costs. |
| `/grindstone` | `/grindstone` | `essentialsdx.command.grindstone` | Open a portable grindstone. |
| `/smithingtable`, `/smithing` | `/smithingtable` | `essentialsdx.command.smithingtable` | Open a portable smithing table. |
| `/loom` | `/loom` | `essentialsdx.command.loom` | Open a portable loom. |
| `/enchantingtable`, `/enchanttable` | `/enchantingtable` | `essentialsdx.command.enchantingtable` | Open a portable enchanting table with normal costs. |
| `/enderchest`, `/ec` | `/enderchest` | `essentialsdx.command.enderchest` | Open an ender chest. |
| `/invsee` | `/invsee <player>` | `essentialsdx.command.invsee` | Inspect an online player's inventory. |
| `/vanish`, `/v` | `/vanish` | `essentialsdx.command.vanish` | Toggle administrative vanish. |
| `/ping` | `/ping [player]` | `essentialsdx.command.ping` | Show connection latency. |
| `/near` | `/near` | `essentialsdx.command.near` | List nearby players. |
| `/whois` | `/whois <player>` | `essentialsdx.command.whois` | Show safe public information about a player. |
| `/rules` | `/rules` | `essentialsdx.command.rules` | Display the server rules. |
| `/clearinventory`, `/ci`, `/clear` | `/clearinventory [player] [confirm]` | `essentialsdx.command.clearinventory` | Clear an inventory with explicit confirmation. |
| `/top` | `/top` | `essentialsdx.command.top` | Teleport to the highest safe surface above you. |
| `/jump` | `/jump` | `essentialsdx.command.jump` | Teleport to the block you are looking at. |
| `/suicide` | `/suicide` | `essentialsdx.command.suicide` | End your current life. |
| `/gmc` | `/gmc` | `essentialsdx.command.gmc` | Switch to creative mode. |
| `/gms` | `/gms` | `essentialsdx.command.gms` | Switch to survival mode. |
| `/gma` | `/gma` | `essentialsdx.command.gma` | Switch to adventure mode. |
| `/gmsp` | `/gmsp` | `essentialsdx.command.gmsp` | Switch to spectator mode. |
| `/restart` | `/restart [confirm\|cancel]` | `essentialsdx.command.restart` | Reviewed title countdown; native restart or configured external relaunch. See RESTART.md. |

## Administrative workflows

- `/edx reload preview` then `/edx reload confirm`: validates the complete candidate, previews changes and backs up the last-good configuration. A changed or expired review must be repeated.
- `/edx setup`: stage owner settings; review before saving. LuckPerms templates create new groups only and never assign players.
- `/edx storage pending [page]`, `/edx storage transaction <UUID>`, `/edx storage audit <UUID>`, `/edx storage backup`: inspect the full paged SQL recovery backlog, transaction results and durable staff recovery actions; create verified SQLite backups.
- `/edx storage recover <UUID>` then `/edx storage recover <UUID> confirm`: review and replay only a checkpointed, safely recoverable credit. Other states need manual reconciliation; see [storage recovery](STORAGE_RECOVERY.md).
- `/edx storage cancel <UUID>` then `/edx storage cancel <UUID> confirm`: 0.2.12 reviewed cancellation of an unstarted **PREPARED** reservation. Requires the extra `essentialsdx.admin.storage.cancel` node. No items or money change; the original record and staff audit remain. Later states are refused, including a sale that advanced after preview.
- `/edx debug` is an alias for the performance subcommand. JVM heap is server-wide, not plugin-only.
- Punishment/revocation input, evidence rules and role ceilings are explained in [permissions](PERMISSIONS.md) and `modules/moderation/policy.yml`.

Root administration requires both `essentialsdx.command.essentialsdx` and the matching `essentialsdx.admin.<subcommand>`. Console omits the leading slash. Native workstation layouts and [Folia safety restrictions](FOLIA.md) remain platform-dependent.
