# EssentialsDX 0.3.3 — all-command audit inventory

October 19, 2026. See the [full audit](FULL_AUDIT_2026-10-19.md) for findings, exact artifact identity and boundaries.

Every one of these 117 canonical bindings passed its existing shared routing/base-permission/module/command-switch tests in this audit's rerun. Aliases are checked by that shared matrix. These use mocked handlers: they do **not** prove command execution succeeds.

The line column measures only the named production entry method (all overloads), not downstream helpers or every argument/action. `0/N` means no execution by the baseline unit tests, not an absent feature or a claim of no historical native tests. Native protocol audits are not included in JaCoCo. The source locations link to the actual production entry classes.

| Command | Aliases | Module | Entry point | Baseline entry lines covered/total | New audit finding or native scope |
|---|---|---|---|---:|---|
| `/afk` | — | AFK | [AfkManager.command](../src/main/java/com/dravorax/essentialsdx/afk/AfkManager.java) | 7/8 | No new native feature-success claim |
| `/announcement` | — | ANNOUNCEMENTS | [AnnouncementManager.command](../src/main/java/com/dravorax/essentialsdx/announcement/AnnouncementManager.java) | 16/18 | No new native feature-success claim |
| `/anvil` | — | WORKSTATIONS | [WorkstationCommands.open](../src/main/java/com/dravorax/essentialsdx/command/WorkstationCommands.java) | 0/27 | No new native feature-success claim |
| `/back` | — | TELEPORT | [DestinationCommands.back](../src/main/java/com/dravorax/essentialsdx/command/DestinationCommands.java) | 0/5 | No new native feature-success claim |
| `/balance` | bal,money | ECONOMY | [EconomyCommands.balance](../src/main/java/com/dravorax/essentialsdx/command/EconomyCommands.java) | 0/13 | No new native feature-success claim |
| `/baltop` | — | ECONOMY | [EconomyCommands.balanceTop](../src/main/java/com/dravorax/essentialsdx/command/EconomyCommands.java) | 0/11 | No new native feature-success claim |
| `/ban` | — | MODERATION | [ModerationCommands.ban](../src/main/java/com/dravorax/essentialsdx/command/ModerationCommands.java) | 0/1 | No new native feature-success claim |
| `/banip` | — | IP_BANS | [AccessController.banIp](../src/main/java/com/dravorax/essentialsdx/access/AccessController.java) | 0/12 | No new native feature-success claim |
| `/book` | — | ITEMS | [ItemCommands.book](../src/main/java/com/dravorax/essentialsdx/command/ItemCommands.java) | 0/24 | No new native feature-success claim |
| `/cases` | — | MODERATION | [CaseCommands.cases](../src/main/java/com/dravorax/essentialsdx/command/CaseCommands.java) | 21/38 | No new native feature-success claim |
| `/clearhistory` | — | MODERATION | [ModerationCommands.clearHistory](../src/main/java/com/dravorax/essentialsdx/command/ModerationCommands.java) | 0/5 | No new native feature-success claim |
| `/clearinventory` | ci,clear | UTILITY | [UtilityCommands.clearInventory](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/20 | No new native feature-success claim |
| `/commandspy` | — | STAFF | [StaffCommands.commandSpy](../src/main/java/com/dravorax/essentialsdx/command/StaffCommands.java) | 0/6 | No new native feature-success claim |
| `/countdown` | — | COUNTDOWN | [CountdownService.command](../src/main/java/com/dravorax/essentialsdx/command/CountdownService.java) | 22/25 | No new native feature-success claim |
| `/delhome` | — | HOMES | [DestinationCommands.deleteHome](../src/main/java/com/dravorax/essentialsdx/command/DestinationCommands.java) | 9/12 | No new native feature-success claim |
| `/delwarp` | — | WARPS | [DestinationCommands.deleteWarp](../src/main/java/com/dravorax/essentialsdx/command/DestinationCommands.java) | 6/8 | No new native feature-success claim |
| `/eco` | — | ECONOMY | [EconomyCommands.eco](../src/main/java/com/dravorax/essentialsdx/command/EconomyCommands.java) | 0/10 | No new native feature-success claim |
| `/enchant` | — | ITEMS | [ItemCommands.enchant](../src/main/java/com/dravorax/essentialsdx/command/ItemCommands.java) | 0/21 | Native smoke only |
| `/enchantingtable` | enchanttable | WORKSTATIONS | [WorkstationCommands.open](../src/main/java/com/dravorax/essentialsdx/command/WorkstationCommands.java) | 0/27 | No new native feature-success claim |
| `/enderchest` | ec | UTILITY | [UtilityCommands.enderChest](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/18 | No new native feature-success claim |
| `/essentialsdx` | edx,essentials | CORE | [AdminCommands.execute](../src/main/java/com/dravorax/essentialsdx/command/AdminCommands.java) | 9/25 | No new native feature-success claim |
| `/feed` | — | UTILITY | [UtilityCommands.feed](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/3 | No new native feature-success claim |
| `/firstjoin` | — | PLAYER | [PlayerCommands.firstJoin](../src/main/java/com/dravorax/essentialsdx/command/PlayerCommands.java) | 0/1 | No new native feature-success claim |
| `/firstspawn` | — | SPAWN | [DestinationCommands.firstSpawn](../src/main/java/com/dravorax/essentialsdx/command/DestinationCommands.java) | 0/6 | No new native feature-success claim |
| `/fly` | — | UTILITY | [UtilityCommands.fly](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/3 | No new native feature-success claim |
| `/flyspeed` | — | UTILITY | [SpeedCommands.fly](../src/main/java/com/dravorax/essentialsdx/command/SpeedCommands.java) | 1/1 | No new native feature-success claim |
| `/freeze` | — | MODERATION | [ModerationCommands.freeze](../src/main/java/com/dravorax/essentialsdx/command/ModerationCommands.java) | 0/1 | No new native feature-success claim |
| `/give` | — | ITEMS | [ItemCommands.give](../src/main/java/com/dravorax/essentialsdx/command/ItemCommands.java) | 9/15 | No new native feature-success claim |
| `/glow` | — | NICKNAMES | [NicknameCommands.glow](../src/main/java/com/dravorax/essentialsdx/command/NicknameCommands.java) | 7/12 | No new native feature-success claim |
| `/gma` | — | UTILITY | [UtilityCommands.gameModeAdventure](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/1 | No new native feature-success claim |
| `/gmc` | — | UTILITY | [UtilityCommands.gameModeCreative](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/1 | No new native feature-success claim |
| `/gms` | — | UTILITY | [UtilityCommands.gameModeSurvival](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/1 | No new native feature-success claim |
| `/gmsp` | — | UTILITY | [UtilityCommands.gameModeSpectator](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/1 | No new native feature-success claim |
| `/god` | — | UTILITY | [UtilityCommands.god](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/3 | F5: disabled-module damage gate |
| `/grindstone` | — | WORKSTATIONS | [WorkstationCommands.open](../src/main/java/com/dravorax/essentialsdx/command/WorkstationCommands.java) | 0/27 | No new native feature-success claim |
| `/hat` | — | ITEMS | [ItemCommands.hat](../src/main/java/com/dravorax/essentialsdx/command/ItemCommands.java) | 0/12 | Native smoke only |
| `/heal` | — | UTILITY | [UtilityCommands.heal](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/3 | No new native feature-success claim |
| `/help` | — | PLAYER | [PlayerCommands.help](../src/main/java/com/dravorax/essentialsdx/command/PlayerCommands.java) | 0/12 | Native open only |
| `/history` | — | MODERATION | [ModerationCommands.history](../src/main/java/com/dravorax/essentialsdx/command/ModerationCommands.java) | 0/6 | Native open only |
| `/home` | — | HOMES | [DestinationCommands.home](../src/main/java/com/dravorax/essentialsdx/command/DestinationCommands.java) | 20/29 | No new native feature-success claim |
| `/homes` | — | HOMES | [DestinationCommands.listHomes](../src/main/java/com/dravorax/essentialsdx/command/DestinationCommands.java) | 6/10 | Native open only |
| `/hub` | — | HUB | [HubCommands.hub](../src/main/java/com/dravorax/essentialsdx/command/HubCommands.java) | 0/14 | F7: disabled Warps dependency |
| `/ignore` | — | MESSAGING | [MessagingCommands.ignore](../src/main/java/com/dravorax/essentialsdx/command/MessagingCommands.java) | 0/17 | No new native feature-success claim |
| `/inspect` | — | STAFF | [StaffCommands.inspect](../src/main/java/com/dravorax/essentialsdx/command/StaffCommands.java) | 6/10 | No new native feature-success claim |
| `/invsee` | — | UTILITY | [UtilityCommands.inventorySee](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/15 | No new native feature-success claim |
| `/item` | — | ITEMS | [ItemCommands.item](../src/main/java/com/dravorax/essentialsdx/command/ItemCommands.java) | 0/14 | Native smoke only |
| `/itemname` | — | ITEMS | [ItemCommands.itemName](../src/main/java/com/dravorax/essentialsdx/command/ItemCommands.java) | 0/19 | Native smoke only |
| `/jail` | — | MODERATION | [ModerationCommands.jail](../src/main/java/com/dravorax/essentialsdx/command/ModerationCommands.java) | 0/1 | No new native feature-success claim |
| `/jump` | — | UTILITY | [UtilityCommands.jump](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/15 | No new native feature-success claim |
| `/kick` | — | MODERATION | [ModerationCommands.kick](../src/main/java/com/dravorax/essentialsdx/command/ModerationCommands.java) | 0/9 | No new native feature-success claim |
| `/kit` | — | KITS | [KitMenuController.command](../src/main/java/com/dravorax/essentialsdx/menu/KitMenuController.java) | 2/2 | No new native feature-success claim |
| `/kits` | — | KITS | [KitMenuController.command](../src/main/java/com/dravorax/essentialsdx/menu/KitMenuController.java) | 2/2 | Native open only |
| `/lastseen` | — | PLAYER | [PlayerCommands.lastSeen](../src/main/java/com/dravorax/essentialsdx/command/PlayerCommands.java) | 0/1 | No new native feature-success claim |
| `/list` | — | PLAYER | [PlayerCommands.list](../src/main/java/com/dravorax/essentialsdx/command/PlayerCommands.java) | 10/14 | No new native feature-success claim |
| `/loom` | — | WORKSTATIONS | [WorkstationCommands.open](../src/main/java/com/dravorax/essentialsdx/command/WorkstationCommands.java) | 0/27 | No new native feature-success claim |
| `/lore` | — | ITEMS | [ItemCommands.lore](../src/main/java/com/dravorax/essentialsdx/command/ItemCommands.java) | 0/36 | Native smoke only |
| `/maintenance` | — | MAINTENANCE | [AccessController.maintenance](../src/main/java/com/dravorax/essentialsdx/access/AccessController.java) | 0/23 | No new native feature-success claim |
| `/more` | — | ITEMS | [ItemCommands.more](../src/main/java/com/dravorax/essentialsdx/command/ItemCommands.java) | 0/14 | Native smoke only |
| `/motd` | — | PLAYER | [PlayerCommands.motd](../src/main/java/com/dravorax/essentialsdx/command/PlayerCommands.java) | 0/5 | No new native feature-success claim |
| `/msg` | tell,whisper,pm | MESSAGING | [MessagingCommands.message](../src/main/java/com/dravorax/essentialsdx/command/MessagingCommands.java) | 0/14 | R1: public-only mute scope |
| `/mute` | — | MODERATION | [ModerationCommands.mute](../src/main/java/com/dravorax/essentialsdx/command/ModerationCommands.java) | 0/1 | No new native feature-success claim |
| `/namecolor` | — | NICKNAMES | [NicknameCommands.nameColor](../src/main/java/com/dravorax/essentialsdx/command/NicknameCommands.java) | 0/24 | F3: invalid values accepted |
| `/near` | — | UTILITY | [UtilityCommands.near](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/24 | No new native feature-success claim |
| `/nick` | — | NICKNAMES | [NicknameCommands.nick](../src/main/java/com/dravorax/essentialsdx/command/NicknameCommands.java) | 0/46 | F4: legacy RGB policy bypass |
| `/pay` | — | ECONOMY | [EconomyCommands.pay](../src/main/java/com/dravorax/essentialsdx/command/EconomyCommands.java) | 0/12 | No new native feature-success claim |
| `/ping` | — | UTILITY | [UtilityCommands.ping](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/3 | No new native feature-success claim |
| `/playtime` | — | PLAYER | [PlayerCommands.playtime](../src/main/java/com/dravorax/essentialsdx/command/PlayerCommands.java) | 0/7 | No new native feature-success claim |
| `/punish` | — | MODERATION | [ModerationCommands.punish](../src/main/java/com/dravorax/essentialsdx/command/ModerationCommands.java) | 0/9 | No new native feature-success claim |
| `/realname` | — | NICKNAMES | [NicknameCommands.realName](../src/main/java/com/dravorax/essentialsdx/command/NicknameCommands.java) | 14/14 | No new native feature-success claim |
| `/rename` | — | ITEMS | [ItemCommands.itemName](../src/main/java/com/dravorax/essentialsdx/command/ItemCommands.java) | 0/19 | No new native feature-success claim |
| `/renamehome` | — | HOMES | [DestinationCommands.renameHome](../src/main/java/com/dravorax/essentialsdx/command/DestinationCommands.java) | 3/4 | No new native feature-success claim |
| `/repair` | — | ITEMS | [ItemCommands.repair](../src/main/java/com/dravorax/essentialsdx/command/ItemCommands.java) | 0/24 | Native smoke only |
| `/reply` | r | MESSAGING | [MessagingCommands.reply](../src/main/java/com/dravorax/essentialsdx/command/MessagingCommands.java) | 0/15 | No new native feature-success claim |
| `/report` | — | MODERATION | [CaseCommands.report](../src/main/java/com/dravorax/essentialsdx/command/CaseCommands.java) | 0/7 | No new native feature-success claim |
| `/restart` | — | UTILITY | [UtilityCommands.restart](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/1 | No new native feature-success claim |
| `/rtp` | — | RTP | [DestinationCommands.rtp](../src/main/java/com/dravorax/essentialsdx/command/DestinationCommands.java) | 2/2 | No new native feature-success claim |
| `/rules` | — | PLAYER | [UtilityCommands.rules](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/5 | No new native feature-success claim |
| `/seen` | — | PLAYER | [PlayerCommands.seen](../src/main/java/com/dravorax/essentialsdx/command/PlayerCommands.java) | 0/1 | No new native feature-success claim |
| `/sell` | — | ECONOMY | [EconomyCommands.sell](../src/main/java/com/dravorax/essentialsdx/command/EconomyCommands.java) | 0/15 | No new native feature-success claim |
| `/sellall` | — | ECONOMY | [EconomyCommands.sellAll](../src/main/java/com/dravorax/essentialsdx/command/EconomyCommands.java) | 0/7 | No new native feature-success claim |
| `/server` | — | NETWORK | [NetworkCommands.server](../src/main/java/com/dravorax/essentialsdx/command/NetworkCommands.java) | 0/22 | No new native feature-success claim |
| `/setfirstspawn` | — | SPAWN | [DestinationCommands.setFirstSpawn](../src/main/java/com/dravorax/essentialsdx/command/DestinationCommands.java) | 4/5 | No new native feature-success claim |
| `/sethome` | — | HOMES | [DestinationCommands.setHome](../src/main/java/com/dravorax/essentialsdx/command/DestinationCommands.java) | 8/10 | No new native feature-success claim |
| `/setspawn` | — | SPAWN | [DestinationCommands.setSpawn](../src/main/java/com/dravorax/essentialsdx/command/DestinationCommands.java) | 4/5 | No new native feature-success claim |
| `/setwarp` | — | WARPS | [DestinationCommands.setWarp](../src/main/java/com/dravorax/essentialsdx/command/DestinationCommands.java) | 10/13 | No new native feature-success claim |
| `/skull` | — | ITEMS | [ItemCommands.skull](../src/main/java/com/dravorax/essentialsdx/command/ItemCommands.java) | 0/6 | Native smoke only |
| `/smithingtable` | smithing | WORKSTATIONS | [WorkstationCommands.open](../src/main/java/com/dravorax/essentialsdx/command/WorkstationCommands.java) | 0/27 | No new native feature-success claim |
| `/socialspy` | — | STAFF | [StaffCommands.socialSpy](../src/main/java/com/dravorax/essentialsdx/command/StaffCommands.java) | 0/6 | No new native feature-success claim |
| `/spawn` | — | SPAWN | [DestinationCommands.spawn](../src/main/java/com/dravorax/essentialsdx/command/DestinationCommands.java) | 0/5 | No new native feature-success claim |
| `/spectate` | — | STAFF | [StaffCommands.spectate](../src/main/java/com/dravorax/essentialsdx/command/StaffCommands.java) | 0/19 | F2: native exception |
| `/speed` | — | UTILITY | [SpeedCommands.speed](../src/main/java/com/dravorax/essentialsdx/command/SpeedCommands.java) | 1/1 | No new native feature-success claim |
| `/staffchat` | sc | STAFF | [StaffCommands.staffChat](../src/main/java/com/dravorax/essentialsdx/command/StaffCommands.java) | 0/14 | No new native feature-success claim |
| `/sudo` | — | STAFF | [StaffCommands.sudo](../src/main/java/com/dravorax/essentialsdx/command/StaffCommands.java) | 12/18 | No new native feature-success claim |
| `/suicide` | — | UTILITY | [UtilityCommands.suicide](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/2 | No new native feature-success claim |
| `/tempban` | — | MODERATION | [ModerationCommands.tempBan](../src/main/java/com/dravorax/essentialsdx/command/ModerationCommands.java) | 0/1 | No new native feature-success claim |
| `/tempmute` | — | MODERATION | [ModerationCommands.tempMute](../src/main/java/com/dravorax/essentialsdx/command/ModerationCommands.java) | 0/1 | No new native feature-success claim |
| `/top` | — | UTILITY | [UtilityCommands.top](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/10 | No new native feature-success claim |
| `/tpa` | — | TELEPORT | [TpaCommands.requestTo](../src/main/java/com/dravorax/essentialsdx/command/TpaCommands.java) | 1/1 | No new native feature-success claim |
| `/tpaauto` | — | TELEPORT | [TpaCommands.automatic](../src/main/java/com/dravorax/essentialsdx/command/TpaCommands.java) | 13/13 | No new native feature-success claim |
| `/tpaccept` | — | TELEPORT | [TpaCommands.accept](../src/main/java/com/dravorax/essentialsdx/command/TpaCommands.java) | 19/37 | No new native feature-success claim |
| `/tpahere` | — | TELEPORT | [TpaCommands.requestHere](../src/main/java/com/dravorax/essentialsdx/command/TpaCommands.java) | 1/1 | No new native feature-success claim |
| `/tpcancel` | — | TELEPORT | [TpaCommands.cancel](../src/main/java/com/dravorax/essentialsdx/command/TpaCommands.java) | 0/6 | No new native feature-success claim |
| `/tpdeny` | — | TELEPORT | [TpaCommands.deny](../src/main/java/com/dravorax/essentialsdx/command/TpaCommands.java) | 10/24 | No new native feature-success claim |
| `/unban` | — | MODERATION | [ModerationCommands.unban](../src/main/java/com/dravorax/essentialsdx/command/ModerationCommands.java) | 0/1 | No new native feature-success claim |
| `/unbanip` | — | IP_BANS | [AccessController.unbanIp](../src/main/java/com/dravorax/essentialsdx/access/AccessController.java) | 0/5 | No new native feature-success claim |
| `/unenchant` | — | ITEMS | [ItemCommands.unenchant](../src/main/java/com/dravorax/essentialsdx/command/ItemCommands.java) | 0/15 | Native smoke only |
| `/unfreeze` | — | MODERATION | [ModerationCommands.unfreeze](../src/main/java/com/dravorax/essentialsdx/command/ModerationCommands.java) | 0/1 | No new native feature-success claim |
| `/unjail` | — | MODERATION | [ModerationCommands.unjail](../src/main/java/com/dravorax/essentialsdx/command/ModerationCommands.java) | 0/1 | No new native feature-success claim |
| `/unmute` | — | MODERATION | [ModerationCommands.unmute](../src/main/java/com/dravorax/essentialsdx/command/ModerationCommands.java) | 0/1 | No new native feature-success claim |
| `/vanish` | v | VANISH | [UtilityCommands.vanish](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 0/11 | F1: stale bypass revocation |
| `/walkspeed` | — | UTILITY | [SpeedCommands.walk](../src/main/java/com/dravorax/essentialsdx/command/SpeedCommands.java) | 1/1 | No new native feature-success claim |
| `/warn` | — | MODERATION | [ModerationCommands.warn](../src/main/java/com/dravorax/essentialsdx/command/ModerationCommands.java) | 0/1 | No new native feature-success claim |
| `/warnings` | — | MODERATION | [ModerationCommands.warnings](../src/main/java/com/dravorax/essentialsdx/command/ModerationCommands.java) | 0/5 | No new native feature-success claim |
| `/warp` | — | WARPS | [DestinationCommands.warp](../src/main/java/com/dravorax/essentialsdx/command/DestinationCommands.java) | 0/17 | No new native feature-success claim |
| `/warps` | — | WARPS | [DestinationCommands.listWarps](../src/main/java/com/dravorax/essentialsdx/command/DestinationCommands.java) | 0/11 | F6: text discovery ignores listing |
| `/whois` | — | UTILITY | [UtilityCommands.whoIs](../src/main/java/com/dravorax/essentialsdx/command/UtilityCommands.java) | 6/10 | No new native feature-success claim |
| `/workbench` | craft,craftingtable | WORKSTATIONS | [WorkstationCommands.open](../src/main/java/com/dravorax/essentialsdx/command/WorkstationCommands.java) | 0/27 | No new native feature-success claim |

Baseline entry methods not executed: **85/117 command rows** (several commands share one method). This is not the number of absent features or failed commands. Core subcommands, kit subcommands, GUI actions, deferred callbacks and failure states require their own acceptance beyond these root entries.
