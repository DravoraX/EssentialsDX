# Permissions and LuckPerms setup

## Trade and inventory history

| Permission | Default | Access |
| --- | --- | --- |
| `essentialsdx.command.trade` | Everyone | Request and confirm item trades |
| `essentialsdx.command.invrestore` | Operator | Browse inventory history with `/invrestore` |
| `essentialsdx.command.ecrestore` | Operator | Browse ender chest history with `/ecrestore` |
| `essentialsdx.restore.save` | Operator | Add `save` to an authorized history command to capture both containers |
| `essentialsdx.restore.apply.inventory` | Operator | Confirm an inventory replacement with the inventory view permission |
| `essentialsdx.restore.apply.enderchest` | Operator | Confirm an ender chest replacement with the ender chest view permission |

See [Trade and inventory history](TRADE_AND_RESTORE.md) for recovery steps and safeguards.

## Regional workers

The regional variant's `/edx` status command requires `essentialsdx.regional.status`
(default OP). It reuses `essentialsdx.command.rtp`, `essentialsdx.command.spawn`
and `essentialsdx.command.tpa` for travel, plus the existing time-command nodes
listed below. Optional destination permissions are explicitly configured in
`modules/multiregion/config.yml`; no region permission is silently granted.
Optional shared regional homes reuse `essentialsdx.command.home`,
`essentialsdx.command.sethome`, `essentialsdx.command.delhome` and
`essentialsdx.command.renamehome`, plus `essentialsdx.homes.icon` and the
home-limit nodes below. They require
the explicit regional feature flag and a selected real homes provider.
Shared regional warps use `essentialsdx.command.warp` (also `/warps`),
`essentialsdx.command.setwarp` and `essentialsdx.command.delwarp`. Enable
`features.shared-warps` on all workers. Save/delete confirmation checks its own
action node; it does not require warp travel permission. Destination-specific
permissions in `modules/warps/menu.yml` apply to typed travel and countdowns too.
Regional player reports use `essentialsdx.command.report`. Grant staff
`essentialsdx.command.cases` for the shared inbox and its `/reports` alias. Grant
`essentialsdx.cases.manage` separately for changes and
`essentialsdx.cases.teleport` for visits to visible players on the same worker.
Grant `essentialsdx.command.maintenance` to staff who control maintenance and
its shared login allowlist. Use a saved IGN or UUID for login access during maintenance.
For Regional mutes, grant each command node with its matching action node.
`essentialsdx.command.mute` needs `essentialsdx.punish.action.mute`.
`essentialsdx.command.tempmute` needs `essentialsdx.punish.action.temp_mute`.
`essentialsdx.command.unmute` needs `essentialsdx.punish.action.revoke`.
For Regional account bans, `essentialsdx.command.ban` also requires
`essentialsdx.punish.action.ban`. `essentialsdx.command.tempban` requires
`essentialsdx.punish.action.temp_ban`. `essentialsdx.command.unban` requires
`essentialsdx.punish.action.revoke`. Console can revoke offline account bans.
Regional IP bans require `features.shared-ip-bans`. Grant
`essentialsdx.command.banip` and `essentialsdx.punish.action.ip_ban` to staff who
issue these restrictions. `/unbanip` runs from a worker console with
`essentialsdx.command.unbanip` and `essentialsdx.punish.action.revoke`.
Regional `/freeze` and `/unfreeze` both use `essentialsdx.command.freeze`.
Grant `essentialsdx.punish.action.freeze` for applying a freeze and
`essentialsdx.punish.action.revoke` for releasing one.
Regional `/jail` and `/unjail` both use `essentialsdx.command.jail`.
Grant `essentialsdx.punish.action.jail` for issuing jail restrictions and
`essentialsdx.punish.action.revoke` for releasing them.
Regional `/sudo` requires `essentialsdx.command.sudo`. Player staff must
outrank their local target, and the target needs permission to run the
approved EssentialsDX command.

Regional 0.4.20 supports `/punish <player> [--evidence notes-or-case-link]` for
visible online targets on the staff member's worker. Grant
`essentialsdx.command.punish` and the staff role. Also grant the category,
preset and original action permissions, plus the effective action permission
if escalation changes the action type. The defaults require
`essentialsdx.punish.admin` for the BLACKLIST and ADMIN categories. Direct
command switches such as `commands.warn` control their own commands.
See the [Regional punishment setup](MULTIREGION.md#reviewed-punishment-presets-0420).

Regional 0.4.21 supports `/spectate off` and bare `/spectate` with
`essentialsdx.command.spectate` (default OP). The player must have an active
worker session. Enable Staff and its `commands.spectate` switch in
`modules/staff/config.yml`. In 0.4.24 this same permission also allows
nearby, owner-safe named cameras on the worker.
See [exiting spectator mode](MULTIREGION.md#exiting-spectator-mode-0421).
Install one variant per server.

### Regional sales and recovery (0.4.23)

The source change reuses existing permission names; no sale access is granted to
ordinary players. Enable `features.shared-sales` only after all workers upgrade.
The Economy module, command switches and sale-price policy still apply.

| Permission | Regional capability |
|---|---|
| `essentialsdx.command.sell` | `/sell` and `/sell hand`; the configured selection menu or held-stack sale. |
| `essentialsdx.command.sellall` | `/sellall`, when bulk selling is also enabled. |
| `essentialsdx.regional.status` + `essentialsdx.admin.storage` | Read `/edx storage pending [page]`, `transaction <UUID>` and `audit <UUID>`. Player viewers also need a current worker session; private replies recheck permissions. |
| The two storage-read nodes above + `essentialsdx.admin.storage.cancel` | **Local worker console only**, not players or RCON: preview `cancel <UUID> <reason>` and confirm the exact one-use token within 60 seconds. |

All five listed permissions default to OP. A permission cannot override
the origin-worker, offline/admission or exact-record checks. Cancellation neither
credits money nor returns items. Regional has no `/edx storage recover` credit
override or SQLite backup action. Its `transaction` action reads Regional sale
metadata; `audit` reads confirmed cancellation events, not every inventory change.
See [Regional recovery](STORAGE_RECOVERY.md#regional-shared-sales-0423).

## 0.2.16 travel-selector clarification

No nodes were added or renamed. Warp/RTP cards use `essentialsdx.command.warp`
and `essentialsdx.command.rtp`; destination-specific RTP permissions still apply
in the RTP service. `/tpa`, `/tpahere`, `/tpaccept` and `/tpdeny` intentionally share
`essentialsdx.command.tpa`, with separate command switches under the teleport
module. Do not invent a `.command.tpahere` node to grant this selector.

A menu belongs to its opener, and old cards cannot survive a successful settings
reload or an access revocation. Reopen the command and review the current cards.
Only ordinary left/right clicks select; shift/hotbar/drop/offhand shortcuts never
confirm. Direction text lives in `modules/teleport/tpa-menu.yml`: `player-lore`
for `/tpa`, `player-here-lore` for `/tpahere`. That checkpoint retained its 201
declared nodes; the four time permissions were added later and are listed below.

## 0.2.15 lookup clarification

No new permission nodes are added. `/realname <complete visible nickname>` still
requires `essentialsdx.command.realname`, including nicknames with spaces. It
searches committed EssentialsDX nicknames/account names, not arbitrary display
names assigned only by another plugin. A normal granted viewer cannot reveal an
EssentialsDX-vanished or natively hidden account through this lookup. The existing
`essentialsdx.vanish.see` bypass applies to EssentialsDX vanish, but does not
override another plugin's native hide rule. A player can resolve their own name.
Console still needs the command permission and the vanish bypass to resolve a
vanished account. `/inspect` retains its existing base-target authority; it does
not gain an invented `.others` node.

The [versioned command inventory](COMMAND_COVERAGE_0_2_15.md) lists all 117 actual
command bindings, shared alias nodes and module switches. Its 466 shared-gate
checks are not a claim that every feature/GUI workflow has completed acceptance.

## Added in 0.2.9

All these nodes default to `op`, not ordinary players. Grant only to reviewed roles.

| Permission | Purpose |
|---|---|
| `essentialsdx.command.maintenance` | Inspect/change durable maintenance and its IGN or optional UUID login allowlist. |
| `essentialsdx.command.banip` | Use `/banip` on an online target; also requires the action node below. |
| `essentialsdx.punish.action.ip_ban` | Approve IP-ban creation, additionally subject to moderation role power/duration rules. |
| `essentialsdx.command.unbanip` | Revoke an IP-ban reference with an audit reason; does not delete its original record. |
| `essentialsdx.kits.command-rewards.receive` | Receive owner-configured, allowlisted command rewards along with an authorized kit grant. |

Maintenance uses durable/configured name and optional UUID allowlists at async
pre-login, without calling permission providers there. `/maintenance allow IGN`
works before the first join; see the [name-based setup guide](OWNER_WORKFLOWS_0_3_2.md#maintenance-using-in-game-names).
OP or a LuckPerms wildcard alone does not bypass maintenance. Allow yourself
explicitly before enabling it. IP-ban enforcement has no permission bypass;
revoke the ban reference. Shared/proxy IPs affect multiple people.

Every EssentialsDX command is opt-in for non-operators. The standalone source tree declares an explicit Bukkit permission for all 122 canonical labels, checks it again at dispatch, and uses the same node for aliases and namespaced forms. Command nodes default to `op` or `false`, never `true`. LuckPerms and other Bukkit-compatible permission managers supply the grants; LuckPerms is optional, not a hard dependency.

This policy controls EssentialsDX only. Vanilla commands and commands owned by another plugin retain their own permission rules. Existing LuckPerms grants, inherited groups, wildcard grants, and contextual permissions still apply; updating the JAR does not erase them. A disabled EssentialsDX module/command remains disabled even when its permission is granted.

This guide covers **all 211 permissions declared by the standalone variant**, the regional-only `essentialsdx.regional.status` node, the runtime `essentialsdx.homes.limit.<number>` and `essentialsdx.kits.<kit-id>` families, and owner-configurable permission gates. The 0.4.21 Regional descriptor declares 166 nodes, reusing 165 Standalone nodes. Command aliases share permissions; they do not create additional nodes. History archiving is included in 0.2.2, not the older 0.2.1 JAR. Unlike other base commands, `essentialsdx.command.*` explicitly excludes `essentialsdx.command.clearhistory`; grant it directly along with `essentialsdx.punish.action.archive` to trusted owners only.

New case/diagnostic permissions (default `op`, not granted to ordinary players):

| Permission | Capability |
|---|---|
| `essentialsdx.command.report` | Submit `/report <player> <reason>` for staff review; never automatically punishes. |
| `essentialsdx.cases.teleport` | Visit visible, online reported players from `/reports`. Also needs `essentialsdx.command.cases`. |
| `essentialsdx.command.cases` | Read private reports, evidence, assignments and case audit events. |
| `essentialsdx.cases.manage` | Edit cases in chat or the confirmed GUI; also requires `essentialsdx.command.cases`. No audit-deletion or punishment authority. |
| `essentialsdx.admin.permissions` | `/edx permissions check <online-player> <command> [self|others]`; also requires `essentialsdx.command.essentialsdx`. |

The inspector resolves real registered aliases, checks permissions on the inspected player's owning
thread and reports module/command switches. `others` is explicit; without it the check means self-use.
Destination/kit permissions, target rank, evidence, cooldowns and external plugin restrictions are
explained as conditional checks, not falsely certified by the inspector. It never changes LuckPerms.
`/edx doctor rtp <destination>` and `/edx doctor report` use `essentialsdx.admin.doctor`.

New presentation commands (both default to `op`, included in `essentialsdx.command.*`):

| Permission | Capability |
|---|---|
| `essentialsdx.command.announcement` | `/announcement <title> [\| subtitle]`: broadcast a configured title. Announcements module must be enabled; automatic adverts can remain disabled. |
| `essentialsdx.command.countdown` | `/countdown [seconds\|cancel]`: start or cancel the shared visual countdown. No restart or command execution. |

Recipient restrictions are separate: `modules/announcements/broadcast.yml:audience-permission`
and `modules/countdown/config.yml:audience-permission` accept an owner-chosen node, or blank
for everyone. Receiving a title never grants permission to send one.

Quick navigation: [LuckPerms examples](#grant-just-what-a-group-needs), [workstations](#portable-workstation-permissions), [all command permissions](#complete-permission-reference), [extra capabilities](#extra-command-capabilities), [limits and bypasses](#home-limits-travel-access-and-bypasses), [custom permissions](#owner-configurable-permissions), [troubleshooting](#diagnose-an-unexpected-grant).

## Grant just what a group needs

Run these as an operator or from the server console. Omit the leading slash in console. Replace `default` with your chosen existing group if needed.

```text
/lp group default permission set essentialsdx.command.help true
/lp group default permission set essentialsdx.command.rules true
/lp group default permission set essentialsdx.command.spawn true
/lp group default permission set essentialsdx.command.home true
/lp group default permission set essentialsdx.command.sethome true
/lp group default permission set essentialsdx.command.workbench true
```

These examples grant only the named capabilities. They do not grant moderation, item creation, flight, economy administration, or server restart. In particular, **do not grant `essentialsdx.command.*` to ordinary players**: it includes powerful staff commands. `/help` is not an administrative wildcard.

## Kits, signs and Discord permissions

These are the additional module nodes; all default to `op` except the two explicitly marked `false`. Module/command switches and per-kit permissions still apply.

| Permission | Capability |
|---|---|
| `essentialsdx.command.kit` | Base `/kit` and `/kits` access; does not unlock any particular kit |
| `essentialsdx.kits.claim` | Collect already-purchased overflow |
| `essentialsdx.kits.edit` | Copy arbitrary items and edit kit contents/costs; trusted administrators only |
| `essentialsdx.kits.upgrade` | Purchase an accessible kit's next tier |
| `essentialsdx.kits.review` | Read uncertain kit operation references by player UUID |
| `essentialsdx.kits.review.abandon` | Regional origin worker console. Review and quarantine an unresolved kit delivery. Also requires `essentialsdx.regional.status` and `essentialsdx.kits.review`. Default OP. |
| `essentialsdx.kits.starter` | Access the bundled starter kit |
| `essentialsdx.kits.boost.vip` | Example configurable rank boost; default **false** |
| `essentialsdx.discord.relay` | Opt in to configured public-chat relay; default **false**, including operators |
| `essentialsdx.signs.create` | Base permission to create action signs |
| `essentialsdx.signs.use` | Base permission to use action signs |
| `essentialsdx.signs.break` | Base permission to remove action signs |
| `essentialsdx.signs.create.kit` | Create kit signs |
| `essentialsdx.signs.create.warp` | Create warp signs |
| `essentialsdx.signs.create.spawn` | Create spawn signs |
| `essentialsdx.signs.create.workbench` | Create workbench signs |
| `essentialsdx.signs.create.balance` | Create balance signs |
| `essentialsdx.signs.use.kit` | Use kit signs; kit command and per-kit access remain required |
| `essentialsdx.signs.use.warp` | Use warp signs; underlying access remains required |
| `essentialsdx.signs.use.spawn` | Use spawn signs; underlying access remains required |
| `essentialsdx.signs.use.workbench` | Use workbench signs; underlying access remains required |
| `essentialsdx.signs.use.balance` | Use balance signs; underlying access remains required |
| `essentialsdx.signs.break.kit` | Remove kit signs |
| `essentialsdx.signs.break.warp` | Remove warp signs |
| `essentialsdx.signs.break.spawn` | Remove spawn signs |
| `essentialsdx.signs.break.workbench` | Remove workbench signs |
| `essentialsdx.signs.break.balance` | Remove balance signs |

New kit IDs default to `essentialsdx.kits.<id>` with no automatically registered/granted node. Configure a custom nonblank permission in `modules/kits/definitions.yml` if preferred; blank still falls back to the per-kit node, never public access. Give a sign user both the base use node and that type's node. No new wildcard grants these extra capabilities to ordinary users. Discord join/quit relays are separately disabled-by-default owner settings; public chat additionally needs the relay permission.

See [Kits](KITS.md), [Signs](SIGNS.md), and [Discord](DISCORD.md) for examples.

## Portable workstation permissions

| Permission | Commands |
|---|---|
| `essentialsdx.command.workbench` | `/workbench`, `/craft`, `/craftingtable` |
| `essentialsdx.command.anvil` | `/anvil` |
| `essentialsdx.command.grindstone` | `/grindstone` |
| `essentialsdx.command.smithingtable` | `/smithingtable`, `/smithing` |
| `essentialsdx.command.loom` | `/loom` |
| `essentialsdx.command.enchantingtable` | `/enchantingtable`, `/enchanttable` |

For example, `/lp group vip permission set essentialsdx.command.anvil true` grants only the anvil command to an existing `vip` group. All six stations also honor `modules/workstations/config.yml`, including module/command/station switches and `disabled-worlds`.

## Shared command nodes

Most commands use `essentialsdx.command.<canonical-label>`. These intentional shared nodes avoid separate grants for synonymous actions:

| Commands | Permission suffix after `essentialsdx.command.` |
|---|---|
| `/home`, `/homes` | `home` |
| `/warp`, `/warps` | `warp` |
| `/tpa`, `/tpahere`, `/tpaccept`, `/tpdeny`, `/tpcancel` | `tpa` |
| `/tpaauto` | `tpaauto` and `tpa` |
| `/msg`, `/tell`, `/whisper`, `/pm`, `/reply`, `/r` | `msg` |
| `/balance`, `/bal`, `/money` | `balance` |
| `/itemname`, `/rename` | `itemname` |
| `/freeze`, `/unfreeze` | `freeze` |
| `/jail`, `/unjail` | `jail` |
| `/clearinventory`, `/clear`, `/ci` | `clearinventory` |
| `/enderchest`, `/ec` | `enderchest` |
| `/staffchat`, `/sc` | `staffchat` |
| `/vanish`, `/v` | `vanish` |
| `/essentialsdx`, `/essentials`, `/edx` | `essentialsdx` |

Administrative actions (other than root help) require both the root permission and their specific `essentialsdx.admin.<subcommand>` permission. `/edx debug` uses `essentialsdx.admin.performance`. For a diagnostics-only role:

```text
/lp group support permission set essentialsdx.command.essentialsdx true
/lp group support permission set essentialsdx.admin.doctor true
/lp group support permission set essentialsdx.admin.performance true
```

The live configuration GUI requires `essentialsdx.admin.admin` as well as the root permission. `essentialsdx.admin.*` includes the root and all administrative subcommands, plus the documented administrative utility grants in `plugin.yml`; reserve it for trusted staff. Punishment category/preset permissions, `.others`, `.unsafe`, home limits, and bypass nodes remain separate capability controls.

## Complete permission reference

The six workstation permissions are listed in the [workstation table above](#portable-workstation-permissions). All other declared permissions are listed below, grouped by feature.

**Defaults:** declared permissions default to **operators only (`op`)**, except `essentialsdx.joinquit.silent`, the four `essentialsdx.role.*` role nodes, `essentialsdx.kits.boost.vip`, `essentialsdx.discord.relay`, and `essentialsdx.teleport.combat.bypass`, which default to **nobody (`false`)**, including operators. The player guide and trade permissions default to all players. A permission grant does not override disabled modules, command switches, safety checks, or Folia restrictions. Extra permissions usually require the relevant base command as well.

### Core commands and administration

| Permission | What it allows |
|---|---|
| `essentialsdx.command.essentialsdx` | Standalone `/essentialsdx`, `/edx`, `/essentials`, and their root help. Required before Standalone administrative subcommands; Regional uses `essentialsdx.regional.status`. |
| `essentialsdx.admin.admin` | `/edx admin`: open and use the live module-configuration GUI. |
| `essentialsdx.admin.info` | `/edx info`: plugin, platform, Java, and provider information. |
| `essentialsdx.admin.doctor` | `/edx doctor`: configuration and installation diagnostics. |
| `essentialsdx.admin.performance` | `/edx performance`, `/edx debug`, `/essentials debug`: runtime counters. |
| `essentialsdx.admin.modules` | `/edx modules`: list module states. |
| `essentialsdx.admin.reload` | `/edx reload [preview\|confirm]`: strictly validate, preview and apply configuration snapshots. |
| `essentialsdx.admin.setup` | `/edx setup`: stage/review owner settings and explicitly create new LuckPerms template groups; assigns no players. |
| `essentialsdx.admin.storage` | Standalone `/edx storage`: inspect SQL transactions/pending sales, create SQLite backups, and review/confirm safe credit recovery. Regional 0.4.23 offers bounded sale inspection and separately authorized cancellation. |
| `essentialsdx.admin.storage.cancel` | Standalone supports review and cancellation of **PREPARED** reservations. Regional 0.4.23 supports local-console cancellation of an exactly reviewed unresolved sale with a reason and one-use token. Both require storage/base access and retain an audit in the same transaction. Default `op`. |
| `essentialsdx.admin.integrations` | `/edx integrations`: inspect detected integrations. |
| `essentialsdx.admin.regions` | `/edx regions`: inspect the region provider and available regions. |
| `essentialsdx.admin.migrate` | `/edx migrate essentialsx [confirm]`: preview or apply an EssentialsX migration. |

The trusted `essentialsdx.admin.*` parent includes cancellation; the narrower
`essentialsdx.admin.storage` permission alone does not. Review wildcard grants
before giving storage access to a support role.

Storage administration in 0.2.13 allows one running action per operator and 16
across the server, with immediate busy rejection instead of more queued workers.
This is not an extra permission or a restriction on ordinary payments/sales.
Recovery/cancellation recheck grants on the sender's owning scheduler before
mutation. If a grant changes during I/O, restore the intended permissions and
perform a fresh preview; an old confirmation cannot be reused.

`essentialsdx.admin.help` opens `/admin help`. Root help needs the root permission and `debug` uses `performance`.

### Homes, warps, spawn, teleportation, and network

| Permission | Commands / access |
|---|---|
| `essentialsdx.command.home` | `/home`, `/homes`: travel to or browse your homes. |
| `essentialsdx.command.sethome` | `/sethome`: create/update a home within your home limit. |
| `essentialsdx.command.delhome` | `/delhome`: delete one of your homes. |
| `essentialsdx.command.renamehome` | `/renamehome <old> <new>` or `/home rename <old> <new>`: review a home rename. Also grant `essentialsdx.command.home` for dashboard access. |
| `essentialsdx.command.warp` | `/warp`, `/warps`: travel to or browse server warps. |
| `essentialsdx.command.setwarp` | `/setwarp`: create/update a server warp. |
| `essentialsdx.command.delwarp` | `/delwarp`: delete a server warp. |
| `essentialsdx.command.spawn` | `/spawn`: travel to regular spawn. |
| `essentialsdx.command.setspawn` | `/setspawn`: set regular spawn. |
| `essentialsdx.command.firstspawn` | `/firstspawn`: travel to first-join spawn. |
| `essentialsdx.command.setfirstspawn` | `/setfirstspawn`: set first-join spawn. |
| `essentialsdx.command.tpa` | `/tpa`, `/tpahere`, `/tpaccept`, `/tpdeny`, `/tpcancel`: the entire teleport-request workflow. |
| `essentialsdx.command.tpaauto` | `/tpaauto [on\|off\|status]`: also requires `essentialsdx.command.tpa`. Automatic incoming `/tpa` consent starts OFF each login and is rechecked on the recipient's thread. `/tpahere` is never automatic. Disable with `modules/teleport/config.yml -> commands.tpaauto: false`; `commands.tpaccept` must also stay enabled for acceptance. |
| `essentialsdx.command.rtp` | `/rtp`: open the selector or request a configured random-teleport destination. A destination can require another permission. |
| `essentialsdx.command.back` | `/back`: return to the saved previous location. |
| `essentialsdx.command.top` | `/top`: travel to a safe surface above you. |
| `essentialsdx.command.jump` | `/jump`: travel to the targeted block. |
| `essentialsdx.command.hub` | `/hub`: use the configured spawn/warp/proxy hub route. |
| `essentialsdx.command.server` | `/server`: connect to an allowed proxy backend. |

### Economy

| Permission | Commands / access |
|---|---|
| `essentialsdx.command.balance` | `/balance`, `/bal`, `/money`: view your balance. Viewing a named player's balance also requires the `.others` node below. |
| `essentialsdx.command.pay` | `/pay`: pay another player, subject to limits and confirmation settings. |
| `essentialsdx.command.eco` | `/eco give`, `/eco take`, `/eco set`: administer balances. **Trusted staff only.** |
| `essentialsdx.command.baltop` | `/baltop`: view the built-in economy leaderboard. |
| `essentialsdx.command.sell` | `/sell`, `/sell hand`: the configured deposit-menu or held-item sale flow. |
| `essentialsdx.command.sellall` | `/sellall`: sell eligible inventory items when bulk selling is enabled. |

### Items

| Permission | Commands / access |
|---|---|
| `essentialsdx.command.give` | `/give`: give items to a player. |
| `essentialsdx.command.item` | `/item`: give yourself items. |
| `essentialsdx.command.more` | `/more`: fill or resize the held stack. |
| `essentialsdx.command.hat` | `/hat`: wear the held item. |
| `essentialsdx.command.repair` | `/repair`: repair the held item; inventory-wide repair additionally needs `.repair.all`. |
| `essentialsdx.command.enchant` | `/enchant`: apply a held-item enchantment, subject to the configured safety policy. This is not the enchanting-table command. |
| `essentialsdx.command.unenchant` | `/unenchant`: remove held-item enchantments. |
| `essentialsdx.command.itemname` | `/itemname`, `/rename`: rename the held item. |
| `essentialsdx.command.lore` | `/lore`: edit held-item lore. |
| `essentialsdx.command.book` | `/book`: edit book metadata/signing state. |
| `essentialsdx.command.skull` | `/skull`: create a player head. |

Item creation, stack expansion, and enchantment editing can affect your server's economy. Do not give these nodes to ordinary survival players unintentionally.

### Player information, chat, and appearance

| Permission | Commands / access |
|---|---|
| `essentialsdx.command.msg` | `/msg`, `/tell`, `/whisper`, `/pm`, `/reply`, `/r`: private messages and replies. |
| `essentialsdx.command.ignore` | `/ignore`: toggle private-message blocking. |
| `essentialsdx.command.seen` | `/seen`: inspect a known player's last-online information. |
| `essentialsdx.command.lastseen` | `/lastseen`: inspect last-online information; this is a separate base node from `/seen`. |
| `essentialsdx.command.firstjoin` | `/firstjoin`: inspect a known player's first-join date. |
| `essentialsdx.command.playtime` | `/playtime`: view recorded playtime. |
| `essentialsdx.command.leaderboards` | `/leaderboards [category]` and `/leaderboard`. View enabled ranking boards. |
| `essentialsdx.command.stats` | `/stats`: view your own configured statistics. |
| `essentialsdx.command.stats.others` | `/stats <player>`: view a visible online player’s statistics. Also grant the base permission. Their balance requires `essentialsdx.command.balance.others`. |
| `essentialsdx.command.list` | `/list`: list visible online players. |
| `essentialsdx.command.help` | `/help`: open the configurable command guide or its text fallback. |
| `essentialsdx.command.motd` | `/motd`: display the configured server message. |
| `essentialsdx.command.rules` | `/rules`: display server rules. |
| `essentialsdx.command.afk` | `/afk`: toggle your AFK state. Automatic AFK detection is configured separately. |
| `essentialsdx.command.nick` | `/nick`: change/reset your nickname. Other-player targeting and formatting have extra nodes below. |
| `essentialsdx.command.realname` | `/realname`: find the account behind an online nickname. |
| `essentialsdx.command.namecolor` | `/namecolor`: apply/reset a name color. Honors `allow-rgb` for hex colors; does not require the separate nick or format.nick grants. |
| `essentialsdx.command.glow` | `/glow [player]`: toggle your glowing outline; an explicit self name also uses only this node. Targeting another player requires `.glow.others`. |
| `essentialsdx.command.ping` | `/ping [player]`: view connection latency. |
| `essentialsdx.command.near` | `/near`: list nearby players, subject to platform restrictions. |
| `essentialsdx.command.whois` | `/whois`: inspect the command's public player information. |

### Utilities and game modes

| Permission | Commands / access |
|---|---|
| `essentialsdx.command.heal` | `/heal [player]`: restore health and remove harmful effects. |
| `essentialsdx.command.feed` | `/feed [player]`: restore hunger/saturation. |
| `essentialsdx.command.fly` | `/fly [player]`: toggle flight. |
| `essentialsdx.command.god` | `/god [player]`: toggle damage immunity. |
| `essentialsdx.command.speed` | `/speed <1-10\|reset> [player]`: persist whichever mode the target is using. |
| `essentialsdx.command.walkspeed` | `/walkspeed <1-10\|reset> [player]`: persist only walking speed. |
| `essentialsdx.command.flyspeed` | `/flyspeed <1-10\|reset> [player]`: persist only flight speed; never grants flight. |
| `essentialsdx.command.clearinventory` | `/clearinventory`, `/clear`, `/ci`: clear an inventory with confirmation. |
| `essentialsdx.command.suicide` | `/suicide`: end your current life. |
| `essentialsdx.command.gmc` | `/gmc [player]`: creative mode. |
| `essentialsdx.command.gms` | `/gms [player]`: survival mode. |
| `essentialsdx.command.gma` | `/gma [player]`: adventure mode. |
| `essentialsdx.command.gmsp` | `/gmsp [player]`: spectator mode. |
| `essentialsdx.command.restart` | `/restart`, `/restart confirm`, `/restart cancel`: reviewed title countdown, cancel and configured restart handoff. **Server administrators only.** |

**Targeting safety:** heal, feed, fly, god, speed, walkspeed, flyspeed, ping, clearinventory and each game-mode command require a separate `.others` grant when targeting another UUID. Naming yourself still needs only the base command. Both grants are rechecked before deferred execution. Console also needs the applicable permissions (normally granted by its implementation). Speed changes recheck access after persistence, before applying the runtime value; [restoration policy](PLAYER_SPEEDS.md) also applies on join.

### Staff and inventory tools

| Permission | Commands / access |
|---|---|
| `essentialsdx.command.staffchat` | `/staffchat`, `/sc`: send a staff message or toggle staff-chat mode. Receiving staff chat has its own node below. |
| `essentialsdx.command.socialspy` | `/socialspy`: toggle private-message observation; also checked when delivering spy messages. |
| `essentialsdx.command.commandspy` | `/commandspy`: toggle command observation; also checked when delivering spy messages. |
| `essentialsdx.command.sudo` | `/sudo`: run an allowed command as an online player. Sensitive command roots and recursive sudo remain blocked. |
| `essentialsdx.command.spectate` | `/spectate off` or bare `/spectate` exits the camera view. `/spectate <player>` attaches on compatible non-Folia Standalone servers. |
| `essentialsdx.command.inspect` | `/inspect`: inspect an online player's status. |
| `essentialsdx.command.invsee` | `/invsee`: access an online player's inventory; cross-player access is restricted on Folia. |
| `essentialsdx.command.enderchest` | `/enderchest`, `/ec`: open your ender chest. Other-player access additionally needs `.enderchest.others`. |
| `essentialsdx.command.vanish` | `/vanish`, `/v`: toggle vanish. Seeing vanished players has a separate node below. |

In 0.2.14, glow/sudo/inspect recheck authorization on the actor's owner before
deferred target work. Reload, disabled commands and expired remote authorization
refuse the action; replies return to the actor. Private inspection output checks
access again before delivery. Sudo/inspect retain their existing base permissions
for remote targets; no new `.others` nodes are invented. Glow keeps its separate
`.others` node. Provider changes after authorization are not an atomic transaction
with a later cross-region mutation; remote authorization expires after one second.

### Moderation

| Permission | Commands / access |
|---|---|
| `essentialsdx.command.punish` | `/punish <player> [--evidence notes-or-case-link]` opens the punishment menu. Category, preset and action gates still apply. |
| `essentialsdx.command.kick` | `/kick`: kick and record the action. |
| `essentialsdx.command.ban` | `/ban`: apply a permanent ban. |
| `essentialsdx.command.tempban` | `/tempban`: apply a temporary ban. |
| `essentialsdx.command.unban` | `/unban`: revoke active ban-type punishments. |
| `essentialsdx.command.mute` | `/mute`: apply a permanent mute. |
| `essentialsdx.command.tempmute` | `/tempmute`: apply a temporary mute. |
| `essentialsdx.command.unmute` | `/unmute`: revoke active mutes. |
| `essentialsdx.command.warn` | `/warn`: record a warning. |
| `essentialsdx.command.warnings` | `/warnings <player>`: inspect warnings. |
| `essentialsdx.command.history` | `/history <player>`: inspect visible punishment history. |
| `essentialsdx.command.clearhistory` | `/clearhistory <player> <audit reason>`: review inactive-history archiving; explicit grant (default false), plus archive action below. |
| `essentialsdx.punish.action.archive` | Authorize history archiving after rank checks and confirmation. Default false, including OP. Command permission alone does not grant this. |
| `essentialsdx.history.archived` | `/history <player> all`: read the full retained history and archive audit; also needs command.history. Default false. |
| `essentialsdx.command.freeze` | `/freeze`, `/unfreeze`: apply/revoke a freeze. |
| `essentialsdx.command.jail` | `/jail`, `/unjail`: apply/revoke the current jail-in-place punishment. |

Direct commands and the GUI each require their own base permission and the
`essentialsdx.punish.action.<type>` permission. The menu also checks category
and preset permissions. Regional presets require the original type's action
permission and the resulting type's action permission when escalation changes
the type. Staff must outrank the target and satisfy the role's duration and
evidence policy. Use the GUI to issue a blacklist.

### Punishment actions and staff roles

These action nodes default to **op**. They do not grant the base command, a GUI category, or a staff role.

| Permission | Authorized action |
|---|---|
| `essentialsdx.punish.action.warn` | WARN punishment type, subject to role/evidence policy. |
| `essentialsdx.punish.action.kick` | KICK punishment type, subject to role/evidence policy. |
| `essentialsdx.punish.action.mute` | MUTE punishment type, subject to role/evidence policy. |
| `essentialsdx.punish.action.temp_mute` | TEMP_MUTE punishment type, subject to role/evidence policy. |
| `essentialsdx.punish.action.ban` | BAN punishment type, subject to role/evidence policy. |
| `essentialsdx.punish.action.temp_ban` | TEMP_BAN punishment type, subject to role/evidence policy. |
| `essentialsdx.punish.action.blacklist` | BLACKLIST punishment type, subject to role/evidence policy. |
| `essentialsdx.punish.action.freeze` | FREEZE punishment type, subject to role/evidence policy. |
| `essentialsdx.punish.action.jail` | JAIL punishment type, subject to role/evidence policy. |
| `essentialsdx.punish.action.revoke` | Revoke active punishments with an audit reason. |

Role nodes default to **false, including operators**. Operators independently have power 100; console is trusted.
Customize `modules/moderation/policy.yml` before assigning roles.

| Permission | Default policy |
|---|---|
| `essentialsdx.role.helper` | Power 10; up to 1 hour; no permanent punishments. |
| `essentialsdx.role.moderator` | Power 30; up to 7 days; no permanent punishments. |
| `essentialsdx.role.admin` | Power 70; up to 30 days; permanent allowed. |
| `essentialsdx.role.owner` | Power 100; unlimited finite duration; permanent allowed. |

Highest power wins. No assigned role means power 0 and no punishment authority. Equal/higher ranks and self-targets are protected.
Online/offline LuckPerms protection conservatively includes contextual roles. Without LuckPerms, offline staff targets are refused
instead of assuming a player has no rank. Action permissions remain required even for operators.

Example helper GUI grants:

```text
/lp group helper permission set essentialsdx.command.punish true
/lp group helper permission set essentialsdx.role.helper true
/lp group helper permission set essentialsdx.punish.action.warn true
/lp group helper permission set essentialsdx.punish.action.temp_mute true
```

Use `/punish Player --evidence case-link-or-notes` to supply evidence.
The default policy requires notes for BAN, TEMP_BAN and BLACKLIST.
For a first warning with the default policy, open `/punish Player` and select
CHAT → Excessive Caps. The evidence line shows **None supplied**.
Escalation shows the actual action and duration in the final review. Confirm a
Regional review once within 60 seconds. A change to permissions, worker
session, configuration, or previous offence count requires a new review.
`/unban Player appeal accepted`, `/unmute Player appeal accepted`, `/unfreeze`, and `/unjail` require the
existing base permission plus `essentialsdx.punish.action.revoke`; the revocation records actor, date and reason without deleting history.

### Extra command capabilities

These are the **17 declared sub-permissions** beneath individual command nodes. Grant the base command too; an extra node alone does not grant it.

| Permission | Additional access / requirements |
|---|---|
| `essentialsdx.command.heal.others` | Target another player with /heal. Requires `essentialsdx.command.heal` too. |
| `essentialsdx.command.feed.others` | Target another player with /feed. Requires `essentialsdx.command.feed` too. |
| `essentialsdx.command.fly.others` | Target another player with /fly. Requires `essentialsdx.command.fly` too. |
| `essentialsdx.command.god.others` | Target another player with /god. Requires `essentialsdx.command.god` too. |
| `essentialsdx.command.speed.others` | Target another player with /speed. Requires `essentialsdx.command.speed` too. |
| `essentialsdx.command.walkspeed.others` | Target another player with /walkspeed. Requires `essentialsdx.command.walkspeed` too. |
| `essentialsdx.command.flyspeed.others` | Target another player with /flyspeed. Requires `essentialsdx.command.flyspeed` too. |
| `essentialsdx.command.clearinventory.others` | Target another player with /clearinventory. Requires `essentialsdx.command.clearinventory` too. |
| `essentialsdx.command.gmc.others` | Target another player with /gmc. Requires `essentialsdx.command.gmc` too. |
| `essentialsdx.command.gms.others` | Target another player with /gms. Requires `essentialsdx.command.gms` too. |
| `essentialsdx.command.gma.others` | Target another player with /gma. Requires `essentialsdx.command.gma` too. |
| `essentialsdx.command.gmsp.others` | Target another player with /gmsp. Requires `essentialsdx.command.gmsp` too. |
| `essentialsdx.command.ping.others` | Target another player with /ping. Requires `essentialsdx.command.ping` too. |
| `essentialsdx.command.balance.others` | View a named player's balance using `/balance`, `/bal`, or `/money`. |
| `essentialsdx.command.enderchest.others` | Open another online player's ender chest, where supported. Folia restrictions still apply. |
| `essentialsdx.command.nick.others` | Use `/nick` to change/reset another online player's nickname. |
| `essentialsdx.command.glow.others` | Use `/glow` on another online player. |
| `essentialsdx.command.repair.all` | `/repair all`, only when `modules/items/config.yml` `allow-repair-all` is enabled. |
| `essentialsdx.command.enchant.unsafe` | Bypass the normal item compatibility/max-level check only when `allow-unsafe-enchantments` is enabled. The command's other bounds still apply. |

### Formatting, staff visibility, notifications, and silent joins

| Permission | What it allows |
|---|---|
| `essentialsdx.format.items` | Parse supported formatting in item names and lore. Requires the corresponding item-editing command. |
| `essentialsdx.format.nick` | Parse nickname formatting when `allow-minimessage` is enabled; RGB/gradient policy still applies. |
| `essentialsdx.format.nick.placeholders` | Expand nickname PlaceholderAPI input when enabled and PlaceholderAPI is available. This does not grant a nickname command. |
| `essentialsdx.staffchat.receive` | Receive staff-chat messages. It does not grant permission to send them. |
| `essentialsdx.moderation.notify` | Receive new-punishment staff notifications when moderation broadcasts are enabled. |
| `essentialsdx.punish.admin` | Access the default BLACKLIST and ADMIN punishment categories and the sensitive presets that use this node. Also requires `/punish` access. Category/preset settings can change this gate. |
| `essentialsdx.vanish.see` | See vanished players; include them in `/list` when the staff-list setting allows it. Does not grant `/vanish`. |
| `essentialsdx.joinquit.silent` | Suppress join/quit messages when used as the configured `silent-permission`. **Default: false, even for operators.** The join handler also skips its sound, first-join tutorial/effect, and welcome GUI for a silent join; spawn routing still runs separately. |

### Home limits, travel access, and bypasses

| Permission | What it allows |
|---|---|
| `essentialsdx.homes.unlimited` | Remove the numeric home-count limit. Does not bypass disabled worlds/modules or grant home commands. |
| `essentialsdx.homes.icon` | Choose an allowed icon for your own home. Also requires access to the homes menu. |
| `essentialsdx.rtp.nether` | Access the bundled Nether RTP destination in addition to the base `/rtp` permission. The destination must be enabled and its world loaded. |
| `essentialsdx.rtp.end` | Access the bundled End RTP destination in addition to the base `/rtp` permission. The destination must be enabled and its world loaded. |
| `essentialsdx.rtp.cooldown.bypass` | Bypass the RTP cooldown. Does not grant `/rtp` or destination access. |
| `essentialsdx.teleport.delay.bypass` | Skip the coordinator's configured teleport warm-up. Does not grant teleport commands. |
| `essentialsdx.teleport.move.bypass` | Prevent movement from cancelling a pending teleport countdown, validation, or RTP search. |
| `essentialsdx.teleport.combat.bypass` | Allow protected teleports during PvP combat. Default **false**, including OP; grant explicitly to trusted staff. Does not grant commands or the movement/delay bypasses. |
| `essentialsdx.antiabuse.bypass` | Bypass the anti-abuse listener's command/chat checks: blocked command prefixes, login grace, command/chat/TPA/MSG rates, repeat detection, and advertising. Does not grant command permissions or disable the separate tab-filter/staff-audit handlers. **Trusted staff only.** |
| `essentialsdx.antiabuse.advertising.bypass` | Bypass only chat advertising detection. Other anti-abuse checks still apply. |

The Overworld RTP profile has no additional destination permission by default; the base `essentialsdx.command.rtp` grant is still required.

#### Numbered home limits (runtime family)

`essentialsdx.homes.limit.<number>` is checked dynamically rather than declared one node at a time in `plugin.yml`. Replace `<number>` with an integer from **1 to 100**, limited by `config.yml` `homes.maximum-configurable-limit` (default 100). For example:

```text
/lp group default permission set essentialsdx.command.sethome true
/lp group default permission set essentialsdx.command.home true
/lp group default permission set essentialsdx.homes.limit.3 true
/lp group vip permission set essentialsdx.homes.limit.10 true
```

The highest granted number within the configured maximum wins; `essentialsdx.homes.unlimited` takes precedence. With no numbered grant, `homes.default-limit` is used (default 5 for new installations; existing explicit settings stay unchanged). A numbered grant can be lower than the configured default. `.limit.0` is not checked; disable `/sethome` or use a zero configured default for a no-new-homes policy. Numbers above the configured maximum are ignored, not clamped into a valid permission. Give non-op groups explicit numbered nodes; these dynamic nodes do not create public command access.

### Wildcard / parent permissions

| Permission | Declared Bukkit child grants |
|---|---|
| `essentialsdx.command.*` | Base commands including item creation, moderation, sudo, game modes, and restart; explicitly excludes protected clearhistory. **Never use as a normal-player shortcut.** |
| `essentialsdx.admin.*` | The administrative root, all eleven `essentialsdx.admin.<subcommand>` nodes above, and the additional base command nodes listed below. Also identifies players for the optional staff command audit. |

The extra command children explicitly declared under `essentialsdx.admin.*` are:

```text
essentialsdx.command.setwarp
essentialsdx.command.delwarp
essentialsdx.command.setspawn
essentialsdx.command.setfirstspawn
essentialsdx.command.restart
essentialsdx.command.heal
essentialsdx.command.feed
essentialsdx.command.fly
essentialsdx.command.god
essentialsdx.command.speed
essentialsdx.command.workbench
essentialsdx.command.enderchest
essentialsdx.command.invsee
essentialsdx.command.vanish
essentialsdx.command.near
essentialsdx.command.whois
essentialsdx.command.clearinventory
```

These are the plugin's explicit Bukkit child lists, not a promise about how every permission manager resolves wildcard inheritance. Check effective permissions before relying on a wildcard's scope. The plugin does not declare a separate `essentialsdx.*` parent or feature-wide parents such as `essentialsdx.homes.*`. Prefer exact nodes for ordinary players and limited staff roles. `essentialsdx.admin.*` is not a substitute for all moderation/formatting permissions; inspect the actual grants your manager provides.

### Owner-configurable permissions

These settings accept a permission string chosen by the server owner. Consequently, a finite built-in list cannot enumerate every custom node your server might use. Set the exact same string in YAML and LuckPerms, then open `/edx reload` and click the green Apply block after reviewing. Console uses `/edx reload preview`, then `/edx reload confirm`. For the optional gates below, `permission: ""` means no **additional** gate, not a grant of the base command.

| File | Setting | Meaning |
|---|---|---|
| `modules/warps/menu.yml` | `destinations.<warp-id>.permission` | Additional permission for that saved warp in the GUI and typed `/warp <name>`, rechecked during warm-up. Empty requires only the normal warp command gate. |
| `modules/moderation/policy.yml` | `roles.<id>.permission` | Assign a named duration/power policy; highest granted power wins. |
| `modules/rtp/worlds.yml` | `destinations.<id>.permission` | Extra permission for that destination. Default Nether/End nodes are listed above; Overworld is blank. |
| `modules/moderation/punish-menu.yml` | `categories.<category>.permission` | Extra permission for a punishment category. CHAT/BAN use the base punish node; BLACKLIST/ADMIN use the admin-punish node by default. |
| `modules/moderation/config.yml` | `punishments.<id>.permission` | Extra permission for an individual punishment preset, in addition to its category and base punish access. |
| `modules/player/help-menu.yml` | `categories.<id>.permission` | Gate visibility/access to a help category, in addition to `/help` access. |
| `modules/player/help-menu.yml` | `categories.<id>.entries.<entry>.permission` | Gate visibility of a help entry. Hiding/showing a guide entry never grants the actual command. |
| `modules/announcements/content.yml` | `groups.<group>.permission` | Restrict the audience for an announcement group. Blank means no group restriction. |
| `modules/announcements/content.yml` | `groups.<group>.announcements.<id>.permission` | Further restrict one announcement. A player must pass both group and entry gates. |
| `modules/joinquit/config.yml` | `silent-permission` | Replace the built-in silent-join/quit node with your chosen node. Use a non-blank node here; it is not an optional blank-to-disable gate. |

For example, set an added RTP profile's `permission` to `yourserver.rtp.resource`, then grant it alongside the base command:

```text
/lp group vip permission set essentialsdx.command.rtp true
/lp group vip permission set yourserver.rtp.resource true
```

`yourserver.rtp.resource` and the commented announcement example `yourserver.rank.vip` are owner-defined examples, not permissions automatically registered or granted by EssentialsDX. Adding a custom gate does not require changing `plugin.yml`.

## Shared regional homes

Regional workers can opt into shared homes with
`modules/multiregion/config.yml -> features.shared-homes: true`. The existing
`essentialsdx.command.home`, `essentialsdx.command.sethome`,
`essentialsdx.command.delhome` and `essentialsdx.command.renamehome` nodes apply;
`/homes` uses the home node. Each GUI confirmation checks its own action permission.
Granting only sethome allows its confirmation without granting home travel.
`essentialsdx.homes.limit.<number>` and `essentialsdx.homes.unlimited` govern the
allowance, with a regional storage safety ceiling of 1,000 homes per player.
No homes are imported from local YAML files. Regional settings require restart.

## World time

| Permission | Allows |
|---|---|
| `essentialsdx.command.day` | `/day [world]` |
| `essentialsdx.command.night` | `/night [world]` |
| `essentialsdx.command.afternoon` | `/afternoon [world]` |
| `essentialsdx.time.worlds` | A player may name a world other than their own; the base command node is still required. |

All four default to operators only. The Time module, per-command switches and
allowed-worlds list remain additional gates. Console must specify a world.

## Diagnose an unexpected grant

```text
/lp user PlayerName permission check essentialsdx.command.anvil
/lp user PlayerName permission unset essentialsdx.command.anvil
```

`unset` removes the direct node; an inherited group can still grant it. Review the user's parent groups, contexts, and any `*` or `essentialsdx.command.*` grant. Use an explicit `false` node when your permission policy requires a denial. Check that the player is not an operator and that the command belongs to EssentialsDX rather than another plugin.

Paper can hide denied commands from its command tree and display vanilla “Unknown command” before the plugin executor runs. That is expected, not a bypass. EssentialsDX shows its configured access-denied message when the request reaches its own checks. Relevant GUI actions and portable workstation opening recheck permissions on the player's scheduler.

Official reference: [LuckPerms command usage](https://luckperms.net/wiki/Command-Usage).

## Player settings

| Permission | Access |
|---|---|
| `essentialsdx.command.settings` | Open and change personal settings. |
| `essentialsdx.settings.mob-spawns` | Change the nearby natural hostile-spawn preference when the server enables it. |
