# EssentialsDX 0.4.30 command and permission inventory

Both exact JAR descriptors declare 123 canonical commands. The table compares their packaged base permission and aliases against the reviewed Standalone installation contract. Every command base permission defaults to operator-only or false. An ordinary player requires a permission grant. Additional action and target permissions remain documented in [the permission guide](PERMISSIONS.md).

The module and handler columns describe the Standalone installation contract. Regional uses its corresponding worker services. Its canonical root command is /edx with /essentialsdx and /essentials as aliases. A descriptor and routing check establishes binding and permission coverage. Individual gameplay and deployment outcomes are recorded in the [scale audit](AUDIT_2026-12-18_SCALE.md) and prior native evidence.

| Standalone command | Module | Standalone base permission | Regional base permission | Other Regional labels | Standalone handler |
| --- | --- | --- | --- | --- | --- |
| `/afk` | AFK | `essentialsdx.command.afk` (op) | `essentialsdx.command.afk` (op) | — | `AfkManager.command` |
| `/afternoon` | TIME | `essentialsdx.command.afternoon` (op) | `essentialsdx.command.afternoon` (op) | — | `TimeCommands.afternoon` |
| `/announcement` | ANNOUNCEMENTS | `essentialsdx.command.announcement` (op) | `essentialsdx.command.announcement` (op) | — | `AnnouncementManager.command` |
| `/anvil` | WORKSTATIONS | `essentialsdx.command.anvil` (op) | `essentialsdx.command.anvil` (op) | — | `WorkstationCommands.open` |
| `/back` | TELEPORT | `essentialsdx.command.back` (op) | `essentialsdx.command.back` (op) | — | `DestinationCommands.back` |
| `/balance` | ECONOMY | `essentialsdx.command.balance` (op) | `essentialsdx.command.balance` (op) | /bal, /money | `EconomyCommands.balance` |
| `/baltop` | ECONOMY | `essentialsdx.command.baltop` (op) | `essentialsdx.command.baltop` (op) | — | `EconomyCommands.balanceTop` |
| `/ban` | MODERATION | `essentialsdx.command.ban` (op) | `essentialsdx.command.ban` (op) | — | `ModerationCommands.ban` |
| `/banip` | IP_BANS | `essentialsdx.command.banip` (op) | `essentialsdx.command.banip` (op) | — | `AccessController.banIp` |
| `/book` | ITEMS | `essentialsdx.command.book` (op) | `essentialsdx.command.book` (op) | — | `ItemCommands.book` |
| `/cases` | MODERATION | `essentialsdx.command.cases` (op) | `essentialsdx.command.cases` (op) | /reports | `CaseCommands.cases` |
| `/clearhistory` | MODERATION | `essentialsdx.command.clearhistory` (false) | `essentialsdx.command.clearhistory` (false) | — | `ModerationCommands.clearHistory` |
| `/clearinventory` | UTILITY | `essentialsdx.command.clearinventory` (op) | `essentialsdx.command.clearinventory` (op) | /ci, /clear | `UtilityCommands.clearInventory` |
| `/commandspy` | STAFF | `essentialsdx.command.commandspy` (op) | `essentialsdx.command.commandspy` (op) | — | `StaffCommands.commandSpy` |
| `/countdown` | COUNTDOWN | `essentialsdx.command.countdown` (op) | `essentialsdx.command.countdown` (op) | — | `CountdownService.command` |
| `/day` | TIME | `essentialsdx.command.day` (op) | `essentialsdx.command.day` (op) | — | `TimeCommands.day` |
| `/delhome` | HOMES | `essentialsdx.command.delhome` (op) | `essentialsdx.command.delhome` (op) | — | `DestinationCommands.deleteHome` |
| `/delwarp` | WARPS | `essentialsdx.command.delwarp` (op) | `essentialsdx.command.delwarp` (op) | — | `DestinationCommands.deleteWarp` |
| `/eco` | ECONOMY | `essentialsdx.command.eco` (op) | `essentialsdx.command.eco` (op) | — | `EconomyCommands.eco` |
| `/enchant` | ITEMS | `essentialsdx.command.enchant` (op) | `essentialsdx.command.enchant` (op) | — | `ItemCommands.enchant` |
| `/enchantingtable` | WORKSTATIONS | `essentialsdx.command.enchantingtable` (op) | `essentialsdx.command.enchantingtable` (op) | /enchanttable | `WorkstationCommands.open` |
| `/enderchest` | UTILITY | `essentialsdx.command.enderchest` (op) | `essentialsdx.command.enderchest` (op) | /ec, /echest | `UtilityCommands.enderChest` |
| `/essentialsdx` | CORE | `essentialsdx.command.essentialsdx` (op) | `essentialsdx.regional.status` (op) | /edx, /essentials | `AdminCommands.execute` |
| `/feed` | UTILITY | `essentialsdx.command.feed` (op) | `essentialsdx.command.feed` (op) | — | `UtilityCommands.feed` |
| `/firstjoin` | PLAYER | `essentialsdx.command.firstjoin` (op) | `essentialsdx.command.firstjoin` (op) | — | `PlayerCommands.firstJoin` |
| `/firstspawn` | SPAWN | `essentialsdx.command.firstspawn` (op) | `essentialsdx.command.firstspawn` (op) | — | `DestinationCommands.firstSpawn` |
| `/fly` | UTILITY | `essentialsdx.command.fly` (op) | `essentialsdx.command.fly` (op) | — | `UtilityCommands.fly` |
| `/flyspeed` | UTILITY | `essentialsdx.command.flyspeed` (op) | `essentialsdx.command.flyspeed` (op) | — | `SpeedCommands.fly` |
| `/freeze` | MODERATION | `essentialsdx.command.freeze` (op) | `essentialsdx.command.freeze` (op) | — | `ModerationCommands.freeze` |
| `/give` | ITEMS | `essentialsdx.command.give` (op) | `essentialsdx.command.give` (op) | — | `ItemCommands.give` |
| `/glow` | NICKNAMES | `essentialsdx.command.glow` (op) | `essentialsdx.command.glow` (op) | — | `NicknameCommands.glow` |
| `/gma` | UTILITY | `essentialsdx.command.gma` (op) | `essentialsdx.command.gma` (op) | — | `UtilityCommands.gameModeAdventure` |
| `/gmc` | UTILITY | `essentialsdx.command.gmc` (op) | `essentialsdx.command.gmc` (op) | — | `UtilityCommands.gameModeCreative` |
| `/gms` | UTILITY | `essentialsdx.command.gms` (op) | `essentialsdx.command.gms` (op) | — | `UtilityCommands.gameModeSurvival` |
| `/gmsp` | UTILITY | `essentialsdx.command.gmsp` (op) | `essentialsdx.command.gmsp` (op) | — | `UtilityCommands.gameModeSpectator` |
| `/god` | UTILITY | `essentialsdx.command.god` (op) | `essentialsdx.command.god` (op) | — | `UtilityCommands.god` |
| `/grindstone` | WORKSTATIONS | `essentialsdx.command.grindstone` (op) | `essentialsdx.command.grindstone` (op) | — | `WorkstationCommands.open` |
| `/hat` | ITEMS | `essentialsdx.command.hat` (op) | `essentialsdx.command.hat` (op) | — | `ItemCommands.hat` |
| `/heal` | UTILITY | `essentialsdx.command.heal` (op) | `essentialsdx.command.heal` (op) | — | `UtilityCommands.heal` |
| `/help` | PLAYER | `essentialsdx.command.help` (op) | `essentialsdx.command.help` (op) | — | `PlayerCommands.help` |
| `/history` | MODERATION | `essentialsdx.command.history` (op) | `essentialsdx.command.history` (op) | — | `ModerationCommands.history` |
| `/home` | HOMES | `essentialsdx.command.home` (op) | `essentialsdx.command.home` (op) | — | `DestinationCommands.home` |
| `/homes` | HOMES | `essentialsdx.command.home` (op) | `essentialsdx.command.home` (op) | — | `DestinationCommands.listHomes` |
| `/hub` | HUB | `essentialsdx.command.hub` (op) | `essentialsdx.command.hub` (op) | — | `HubCommands.hub` |
| `/ignore` | MESSAGING | `essentialsdx.command.ignore` (op) | `essentialsdx.command.ignore` (op) | — | `MessagingCommands.ignore` |
| `/inspect` | STAFF | `essentialsdx.command.inspect` (op) | `essentialsdx.command.inspect` (op) | — | `StaffCommands.inspect` |
| `/invsee` | UTILITY | `essentialsdx.command.invsee` (op) | `essentialsdx.command.invsee` (op) | — | `UtilityCommands.inventorySee` |
| `/item` | ITEMS | `essentialsdx.command.item` (op) | `essentialsdx.command.item` (op) | — | `ItemCommands.item` |
| `/itemname` | ITEMS | `essentialsdx.command.itemname` (op) | `essentialsdx.command.itemname` (op) | — | `ItemCommands.itemName` |
| `/jail` | MODERATION | `essentialsdx.command.jail` (op) | `essentialsdx.command.jail` (op) | — | `ModerationCommands.jail` |
| `/jump` | UTILITY | `essentialsdx.command.jump` (op) | `essentialsdx.command.jump` (op) | — | `UtilityCommands.jump` |
| `/kick` | MODERATION | `essentialsdx.command.kick` (op) | `essentialsdx.command.kick` (op) | — | `ModerationCommands.kick` |
| `/kit` | KITS | `essentialsdx.command.kit` (op) | `essentialsdx.command.kit` (op) | — | `KitMenuController.command` |
| `/kits` | KITS | `essentialsdx.command.kit` (op) | `essentialsdx.command.kit` (op) | — | `KitMenuController.command` |
| `/lastseen` | PLAYER | `essentialsdx.command.lastseen` (op) | `essentialsdx.command.lastseen` (op) | — | `PlayerCommands.lastSeen` |
| `/leaderboards` | LEADERBOARDS | `essentialsdx.command.leaderboards` (op) | `essentialsdx.command.leaderboards` (op) | /leaderboard | `LeaderboardMenuController.command` |
| `/list` | PLAYER | `essentialsdx.command.list` (op) | `essentialsdx.command.list` (op) | — | `PlayerCommands.list` |
| `/loom` | WORKSTATIONS | `essentialsdx.command.loom` (op) | `essentialsdx.command.loom` (op) | — | `WorkstationCommands.open` |
| `/lore` | ITEMS | `essentialsdx.command.lore` (op) | `essentialsdx.command.lore` (op) | — | `ItemCommands.lore` |
| `/maintenance` | MAINTENANCE | `essentialsdx.command.maintenance` (op) | `essentialsdx.command.maintenance` (op) | — | `AccessController.maintenance` |
| `/more` | ITEMS | `essentialsdx.command.more` (op) | `essentialsdx.command.more` (op) | — | `ItemCommands.more` |
| `/motd` | PLAYER | `essentialsdx.command.motd` (op) | `essentialsdx.command.motd` (op) | — | `PlayerCommands.motd` |
| `/msg` | MESSAGING | `essentialsdx.command.msg` (op) | `essentialsdx.command.msg` (op) | /tell, /whisper, /pm | `MessagingCommands.message` |
| `/mute` | MODERATION | `essentialsdx.command.mute` (op) | `essentialsdx.command.mute` (op) | — | `ModerationCommands.mute` |
| `/namecolor` | NICKNAMES | `essentialsdx.command.namecolor` (op) | `essentialsdx.command.namecolor` (op) | — | `NicknameCommands.nameColor` |
| `/near` | UTILITY | `essentialsdx.command.near` (op) | `essentialsdx.command.near` (op) | — | `UtilityCommands.near` |
| `/nick` | NICKNAMES | `essentialsdx.command.nick` (op) | `essentialsdx.command.nick` (op) | — | `NicknameCommands.nick` |
| `/night` | TIME | `essentialsdx.command.night` (op) | `essentialsdx.command.night` (op) | — | `TimeCommands.night` |
| `/pay` | ECONOMY | `essentialsdx.command.pay` (op) | `essentialsdx.command.pay` (op) | — | `EconomyCommands.pay` |
| `/ping` | UTILITY | `essentialsdx.command.ping` (op) | `essentialsdx.command.ping` (op) | — | `UtilityCommands.ping` |
| `/playtime` | PLAYER | `essentialsdx.command.playtime` (op) | `essentialsdx.command.playtime` (op) | — | `PlayerCommands.playtime` |
| `/punish` | MODERATION | `essentialsdx.command.punish` (op) | `essentialsdx.command.punish` (op) | — | `ModerationCommands.punish` |
| `/realname` | NICKNAMES | `essentialsdx.command.realname` (op) | `essentialsdx.command.realname` (op) | — | `NicknameCommands.realName` |
| `/rename` | ITEMS | `essentialsdx.command.itemname` (op) | `essentialsdx.command.itemname` (op) | — | `ItemCommands.itemName` |
| `/renamehome` | HOMES | `essentialsdx.command.renamehome` (op) | `essentialsdx.command.renamehome` (op) | — | `DestinationCommands.renameHome` |
| `/repair` | ITEMS | `essentialsdx.command.repair` (op) | `essentialsdx.command.repair` (op) | — | `ItemCommands.repair` |
| `/reply` | MESSAGING | `essentialsdx.command.msg` (op) | `essentialsdx.command.msg` (op) | /r | `MessagingCommands.reply` |
| `/report` | MODERATION | `essentialsdx.command.report` (op) | `essentialsdx.command.report` (op) | — | `CaseCommands.report` |
| `/restart` | UTILITY | `essentialsdx.command.restart` (op) | `essentialsdx.command.restart` (op) | — | `UtilityCommands.restart` |
| `/rtp` | RTP | `essentialsdx.command.rtp` (op) | `essentialsdx.command.rtp` (op) | — | `DestinationCommands.rtp` |
| `/rules` | PLAYER | `essentialsdx.command.rules` (op) | `essentialsdx.command.rules` (op) | — | `UtilityCommands.rules` |
| `/seen` | PLAYER | `essentialsdx.command.seen` (op) | `essentialsdx.command.seen` (op) | — | `PlayerCommands.seen` |
| `/sell` | ECONOMY | `essentialsdx.command.sell` (op) | `essentialsdx.command.sell` (op) | — | `EconomyCommands.sell` |
| `/sellall` | ECONOMY | `essentialsdx.command.sellall` (op) | `essentialsdx.command.sellall` (op) | — | `EconomyCommands.sellAll` |
| `/server` | NETWORK | `essentialsdx.command.server` (op) | `essentialsdx.command.server` (op) | — | `NetworkCommands.server` |
| `/setfirstspawn` | SPAWN | `essentialsdx.command.setfirstspawn` (op) | `essentialsdx.command.setfirstspawn` (op) | — | `DestinationCommands.setFirstSpawn` |
| `/sethome` | HOMES | `essentialsdx.command.sethome` (op) | `essentialsdx.command.sethome` (op) | — | `DestinationCommands.setHome` |
| `/setspawn` | SPAWN | `essentialsdx.command.setspawn` (op) | `essentialsdx.command.setspawn` (op) | — | `DestinationCommands.setSpawn` |
| `/settings` | SETTINGS | `essentialsdx.command.settings` (op) | `essentialsdx.command.settings` (op) | — | `SettingsMenuController.command` |
| `/setwarp` | WARPS | `essentialsdx.command.setwarp` (op) | `essentialsdx.command.setwarp` (op) | — | `DestinationCommands.setWarp` |
| `/skull` | ITEMS | `essentialsdx.command.skull` (op) | `essentialsdx.command.skull` (op) | — | `ItemCommands.skull` |
| `/smithingtable` | WORKSTATIONS | `essentialsdx.command.smithingtable` (op) | `essentialsdx.command.smithingtable` (op) | /smithing | `WorkstationCommands.open` |
| `/socialspy` | STAFF | `essentialsdx.command.socialspy` (op) | `essentialsdx.command.socialspy` (op) | — | `StaffCommands.socialSpy` |
| `/spawn` | SPAWN | `essentialsdx.command.spawn` (op) | `essentialsdx.command.spawn` (op) | — | `DestinationCommands.spawn` |
| `/spectate` | STAFF | `essentialsdx.command.spectate` (op) | `essentialsdx.command.spectate` (op) | — | `StaffCommands.spectate` |
| `/speed` | UTILITY | `essentialsdx.command.speed` (op) | `essentialsdx.command.speed` (op) | — | `SpeedCommands.speed` |
| `/staffchat` | STAFF | `essentialsdx.command.staffchat` (op) | `essentialsdx.command.staffchat` (op) | /sc | `StaffCommands.staffChat` |
| `/stats` | STATS | `essentialsdx.command.stats` (op) | `essentialsdx.command.stats` (op) | — | `StatsMenuController.command` |
| `/sudo` | STAFF | `essentialsdx.command.sudo` (op) | `essentialsdx.command.sudo` (op) | — | `StaffCommands.sudo` |
| `/suicide` | UTILITY | `essentialsdx.command.suicide` (op) | `essentialsdx.command.suicide` (op) | — | `UtilityCommands.suicide` |
| `/tempban` | MODERATION | `essentialsdx.command.tempban` (op) | `essentialsdx.command.tempban` (op) | — | `ModerationCommands.tempBan` |
| `/tempmute` | MODERATION | `essentialsdx.command.tempmute` (op) | `essentialsdx.command.tempmute` (op) | — | `ModerationCommands.tempMute` |
| `/top` | UTILITY | `essentialsdx.command.top` (op) | `essentialsdx.command.top` (op) | — | `UtilityCommands.top` |
| `/tpa` | TELEPORT | `essentialsdx.command.tpa` (op) | `essentialsdx.command.tpa` (op) | — | `TpaCommands.requestTo` |
| `/tpaauto` | TELEPORT | `essentialsdx.command.tpaauto` (op) | `essentialsdx.command.tpaauto` (op) | — | `TpaCommands.automatic` |
| `/tpaccept` | TELEPORT | `essentialsdx.command.tpa` (op) | `essentialsdx.command.tpa` (op) | — | `TpaCommands.accept` |
| `/tpahere` | TELEPORT | `essentialsdx.command.tpa` (op) | `essentialsdx.command.tpa` (op) | — | `TpaCommands.requestHere` |
| `/tpcancel` | TELEPORT | `essentialsdx.command.tpa` (op) | `essentialsdx.command.tpa` (op) | — | `TpaCommands.cancel` |
| `/tpdeny` | TELEPORT | `essentialsdx.command.tpa` (op) | `essentialsdx.command.tpa` (op) | — | `TpaCommands.deny` |
| `/unban` | MODERATION | `essentialsdx.command.unban` (op) | `essentialsdx.command.unban` (op) | — | `ModerationCommands.unban` |
| `/unbanip` | IP_BANS | `essentialsdx.command.unbanip` (op) | `essentialsdx.command.unbanip` (op) | — | `AccessController.unbanIp` |
| `/unenchant` | ITEMS | `essentialsdx.command.unenchant` (op) | `essentialsdx.command.unenchant` (op) | — | `ItemCommands.unenchant` |
| `/unfreeze` | MODERATION | `essentialsdx.command.freeze` (op) | `essentialsdx.command.freeze` (op) | — | `ModerationCommands.unfreeze` |
| `/unjail` | MODERATION | `essentialsdx.command.jail` (op) | `essentialsdx.command.jail` (op) | — | `ModerationCommands.unjail` |
| `/unmute` | MODERATION | `essentialsdx.command.unmute` (op) | `essentialsdx.command.unmute` (op) | — | `ModerationCommands.unmute` |
| `/vanish` | VANISH | `essentialsdx.command.vanish` (op) | `essentialsdx.command.vanish` (op) | /v | `UtilityCommands.vanish` |
| `/walkspeed` | UTILITY | `essentialsdx.command.walkspeed` (op) | `essentialsdx.command.walkspeed` (op) | — | `SpeedCommands.walk` |
| `/warn` | MODERATION | `essentialsdx.command.warn` (op) | `essentialsdx.command.warn` (op) | — | `ModerationCommands.warn` |
| `/warnings` | MODERATION | `essentialsdx.command.warnings` (op) | `essentialsdx.command.warnings` (op) | — | `ModerationCommands.warnings` |
| `/warp` | WARPS | `essentialsdx.command.warp` (op) | `essentialsdx.command.warp` (op) | — | `DestinationCommands.warp` |
| `/warps` | WARPS | `essentialsdx.command.warp` (op) | `essentialsdx.command.warp` (op) | — | `DestinationCommands.listWarps` |
| `/whois` | UTILITY | `essentialsdx.command.whois` (op) | `essentialsdx.command.whois` (op) | — | `UtilityCommands.whoIs` |
| `/workbench` | WORKSTATIONS | `essentialsdx.command.workbench` (op) | `essentialsdx.command.workbench` (op) | /craft, /craftingtable | `WorkstationCommands.open` |

The Regional-only alias `/echest` is included in the labels column. All ordinary Standalone command labels are available on the Regional descriptor.
