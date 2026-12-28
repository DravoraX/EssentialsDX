# EssentialsDX on MultiRegionDX workers

Install [EssentialsDX 0.4.25 Regional](../dist/release-0.4.25/EssentialsDX-0.4.25-Regional.jar)
on managed MultiRegionDX workers. The worker variant includes shared player
services, regional travel and optional shared homes and warps. It requires the installed MultiRegionDX plugin
and private API 1.2 for its baseline mode. API 1.5 network travel is optional.
Install one EssentialsDX variant per server and keep the compile-only SDK out of
`plugins`. Paper, Folia and Purpur are the worker targets. Spigot and ordinary
servers use the [standalone JAR](../dist/release-0.4.25/EssentialsDX-0.4.25.jar).

## Implemented scope

### First-join survival supplies (0.4.31)

Back up shared PostgreSQL and native player data, pause survival admissions,
and upgrade every managed worker before enabling this feature. On every worker
set the following in `modules/multiregion/config.yml` and restart together:

```yaml
features:
  first-join-supplies: true
```

The default is `false`. Each new authenticated UUID gets 15 steak and one
wooden sword, pickaxe, axe, shovel and hoe when its first shared survival
profile is created. Existing shared profiles are excluded. No starter grant
is made in a hub or standalone server.

The entitlement and first profile commit together under the shared player
fence. It follows the player between managed regions and cannot be claimed
a second time by switching workers or reconnecting. Automatic delivery uses
available inventory space and retries retained supplies without dropping items.
No public kit command, kit catalog, kit rank permission or economy charge is
required. Leave `features.shared-kits`, `features.shared-kit-xp` and the Kits
module disabled on servers that do not offer kits.

An interrupted native save retains the origin-worker delivery receipt and
blocks managed transfers until verified or resolved by audited console recovery.
Disabling first-join supplies pauses new grants and queued delivery after
restart. Recovery of an already-started native receipt remains available.
Existing profiles created while the feature is disabled are not backfilled.
[Storage and recovery](STORAGE_RECOVERY.md#regional-kit-storage)


### Shared kits and nearby spectate (0.4.24)

Upgrade every worker and back up the shared database and native player data
before setting `features.shared-kits: true` in `modules/multiregion/config.yml`.
Keep the same Minecraft version and matching kit settings, definitions,
reward policy and economy prices on every worker. Restart the workers after
changes. To revise the catalog, stop kit traffic, copy the reviewed files to
every worker, raise `features.kit-catalog-epoch` across the network, and restart.
PostgreSQL rejects conflicting catalogs and new operations from an older catalog.

`/kits` opens the kit browser. Players can preview a loadout, review and buy
a kit, collect overflow via `/kit claim`, and buy free or money-priced upgrades.
Cooldowns, claim limits, tiers, charges and overflow follow the player.
Command rewards and in-game kit editing remain Standalone features. Regional
refuses a kit configured with active command rewards before charging for a
claim. Edit shared definitions in `modules/kits/definitions.yml`.

A worker confirms delivery after verifying its saved inventory receipt.
Unresolved deliveries block worker handoff until origin recovery or audited
console review. These safeguards remain active when new kit purchases are
disabled. [Shared kit storage and recovery](STORAGE_RECOVERY.md#regional-kit-storage)

`/spectate <player>` follows a nearby visible player in your managed region
on the same worker when Minecraft tracks that target for you. Folia requires ownership of both entities
by the running tick region. `/spectate off` restores the mode from the camera
session. Players subject to a movement restriction can still exit their camera.

### Shared XP kit upgrades (0.4.25)

First upgrade every writer of the shared database. Keep a matched backup of
PostgreSQL and each worker’s native player data. With shared kits enabled, set
`features.shared-kit-xp: true` in `modules/multiregion/config.yml` on every
worker and restart. The default is `false`. Under the applicable upgrade tier
in `modules/kits/definitions.yml`, set `upgrade-money: 0` and the number of
levels to charge, for example `upgrade-levels: 10`. Publish catalog changes
using the same epoch procedure above.

Players use the regular kit upgrade confirmation and need
`essentialsdx.kits.upgrade` plus access to that kit. Set `show-progression: true`
in `modules/kits/menu.yml` to show upgrade controls in the kit browser.
`/kit upgrade <name>` opens the confirmation directly. The worker saves a
receipt with the XP debit before PostgreSQL advances the tier. A pending debit
holds travel until the origin worker can verify its receipt or an operator
resolves the case. Turn off new XP purchases without disabling recovery of
XP debits that already started.
[Storage and recovery](STORAGE_RECOVERY.md#regional-kit-storage)

### Worker vanish (0.4.26)

Set `features.worker-vanish: true` in `modules/multiregion/config.yml` and
restart. Start with legacy travel mode (`network-travel.enabled: false`).
Grant `essentialsdx.command.vanish` to staff who can use `/vanish` or `/v`.
Grant `essentialsdx.vanish.see` to viewers who may still see them. The usual
options in `modules/vanish/config.yml` control native visibility, interaction
protection, quit messages, particles and the action bar.

Vanish lasts for the current worker connection. A managed handoff requires
turning it off. A new login begins visible. EssentialsDX sets the Bukkit
`vanished` metadata read by compatible MultiRegionDX presence samplers.
Proxy and third-party visibility depends on their integration and cache
refresh. Treat this as worker-local moderation.

### Network vanish (0.4.27)

Network vanish keeps the staff player's tab entry and player entity hidden
through managed transfers. The shared EssentialsDX PostgreSQL database
stores the preference, including across reconnects. The Velocity add-on
filters outgoing player packets and removes existing public tab entries.
Each listed proxy must acknowledge the saved visibility revision before a
hidden handoff can begin.

Install the Regional 0.4.27 JAR on every managed worker. Use the worker and
proxy runtimes from your existing MultiRegionDX API 1.5 deployment. Install
`EssentialsDX-Vanish-Proxy-0.4.27.jar` and PacketEvents 2.15.1 **for Velocity**
on every proxy that accepts players. All viewers must use those proxies.
Set `remote-players.enabled: false` in MultiRegionDX on the workers that
participate. That optional feature renders separate mannequin entities and
their UUIDs do not identify the staff account to the proxy filter.

On each worker, keep the Vanish module enabled with
`hide-from-tab-and-player-list: true` and `hide-join-quit-messages: true`.
Use the same list of unique Velocity instance IDs on every worker.

```yaml
network-travel:
  enabled: true
features:
  network-vanish: true
  network-vanish-proxies:
    - edge-eu
    - edge-sa
```

Use the same EssentialsDX database on each worker and proxy. Create a
separate PostgreSQL role for the proxy add-on. After the workers have
created the tables, run the grants in the EssentialsDX database, replacing
`edx_vanish_proxy` with that role. Use a unique ID and protected startup
variables for each Velocity instance.

```sql
GRANT SELECT ON edx_region_vanish, edx_region_vanish_version TO edx_vanish_proxy;
GRANT SELECT, INSERT, UPDATE ON edx_region_vanish_proxy TO edx_vanish_proxy;
```

| Velocity environment variable | Value |
| --- | --- |
| `EDX_VANISH_PROXY_ID` | The unique ID of this instance, for example `edge-eu`. |
| `EDX_VANISH_JDBC_URL` | The EssentialsDX DB URL, for example `jdbc:postgresql://db.example.net:5432/essentialsdx?sslmode=verify-full`. |
| `EDX_VANISH_DB_USER` | The dedicated visibility role. |
| `EDX_VANISH_DB_PASSWORD` | The role's password. Keep it in protected host startup settings. |

On startup, the add-on admits backend connections after its first successful
visibility read and acknowledgement. Keep `essentialsdx.command.vanish`
on the workers for `/vanish`, `/vanish on` and `/vanish off`. Players who
should continue to see hidden staff need `essentialsdx.vanish.see` on their
worker and the Velocity proxy. Network vanish governs tab and player entity
packets. Other plugins can independently disclose usernames through chat,
commands, dashboards or logs.

### Shared sales (0.4.23)

To enable shared sales, stop sale traffic, back up the shared
EssentialsDX PostgreSQL database and native player data together, and upgrade
**all Regional workers** before enabling it. Do not mix old and new sale writers.
Every worker must use the same dedicated EssentialsDX database, separate from
MultiRegionDX's private database; no local balance import or Vault-provider
fallback is introduced.

Change the existing entry in `modules/multiregion/config.yml`, then restart:

```yaml
features:
  shared-sales: true # Default is false; opt in only after the coordinated upgrade.
```

The Economy module, its command switches and `selling.enabled` must also be
enabled. Configure prices in `modules/economy/sell-prices.yml`, select
`selling.price-source: ESSENTIALSDX`, and customize
`modules/economy/sell-menu.yml`. `/sell` opens the selection menu when
`selling.open-menu-on-sell: true`; otherwise it sells the held stack.
`/sell hand` bypasses the menu, and `/sellall` also needs
`selling.sellall-enabled: true`. Grant `essentialsdx.command.sell` and/or
`essentialsdx.command.sellall`; neither is granted to ordinary players by default.
Click or shift-click stacks into the double-chest menu. Click a stack in the
chest to remove it. Closing the chest or clicking the bottom-right button
submits the sale. The native inventory holds the items until the sale processes.

Each sale records its debit intent, worker ID, session and fencing token before
removing items on the player's owner thread. The worker then saves native player
data and verifies the exact operation receipt in that worker's authoritative
player file off-thread. Only proved receipts can complete the original SQL credit
once. A skipped save, missing receipt, stale session or uncertain outcome does
not trigger a guessed credit or refund. Pending Regional sales block managed
travel and contributor capture, even after new sales are switched off.

Reconnect recovery requires the **same origin worker**, current write authority
and matching saved receipt. A different worker cannot credit the record merely
because it sees the shared SQL row or a copied live receipt. Keeping
`shared-sales: false` disables new sales, not pending-record inspection or
eligible same-origin reconciliation. Native saves and PostgreSQL remain separate
persistence domains: independently restored backups and unresolved outcomes need
operator reconciliation.

`/edx storage pending [page]`, `transaction <UUID>` and `audit <UUID>` inspect
Regional records. Console-only `cancel <UUID> <reason>` previews an exact
unresolved sale; its one-use confirmation token expires after 60 seconds.
Cancellation abandons the pending record without crediting or returning items.
Read the [Regional recovery procedure](STORAGE_RECOVERY.md#regional-shared-sales-0423)
before using it.

### Exiting spectator mode (0.4.21)

Use `/spectate off` or bare `/spectate` to detach your own camera and leave
Spectator mode in place. On Regional, this returns you to Survival. Players
already outside Spectator mode keep their current mode. The command requires
an active worker session, `essentialsdx.command.spectate` (default OP), and
`commands.spectate: true` in `modules/staff/config.yml` with Staff enabled.
The command reports when a server rule blocks a camera or mode change.

The 0.4.21 implementation was limited to camera exit. Regional 0.4.24
checks authority around attachment, monitors the current camera on the viewer's
owner, and protects managed handoff while a named camera remains active.

Standalone supports named attachment on compatible non-Folia servers.
Stopping a recorded Standalone session restores the mode the player was
using when the session began. Without a recorded mode, stopping returns an
active spectator to Survival. Standalone checks that the requested camera
and game-mode changes took effect before reporting success.

The exact 0.4.21 Regional JAR passed 169 live checks on two Folia
1.21.11 workers with MultiRegionDX API 1.2. The new checks include a
vanilla-attached camera returning to the player's view without a teleport,
permission denial, and an unchanged mode when already out of Spectator.

### Reviewed punishment presets (0.4.20)

Open `/punish <player> [--evidence notes-or-case-link]` in-game for a visible
online player on your current worker. Select a category and a specific preset.
The final screen shows the actual action, duration, reason, evidence and
previous offence count. Apply the single-use review within 60 seconds.
Use the configured inventory or native dialog menus.

Grant `essentialsdx.command.punish`, a staff role, any configured category
and preset permissions, and the preset's action node. If escalation changes
the action type, grant the new action node too. Staff must outrank the target.
The policy in `modules/moderation/policy.yml` sets role power, duration caps,
permanent restrictions, required evidence, and escalation stages.
The default CHAT and BAN categories use the base command permission.
BLACKLIST and ADMIN use `essentialsdx.punish.admin` by default.

A first warning using CHAT → Excessive Caps accepts `/punish Player` under the
default evidence policy. The review shows **None supplied** when notes are
empty. For WARN, `duration: permanent` represents an immediate notice with a
durable audit entry. By default, BAN, TEMP_BAN and BLACKLIST require evidence.
When required, reopen with `--evidence` followed by a case link or concrete
notes. Preset descriptions serve as guidance.

Use `modules/moderation/config.yml` to configure `commands.punish` and each
`punishments.<id>` definition. Direct command switches such as `commands.warn`
and `commands.tempmute` govern their own commands. The menu uses its own switch
and the preset's permissions. Edit category gates in
`modules/moderation/punish-menu.yml`. Keep the files aligned across workers
and restart the workers after editing them.

Back up PostgreSQL and upgrade every worker. Startup adds an offence ID column
and index to the shared punishment table. Escalation counts completed,
unrevoked uses of the same preset within `escalation.lookback-days`. Expired
or archived records still count within that window. Direct-command and
older Regional records retain their audit history. New preset records carry
the ID used for escalation.

A pending kick or warning receipt can hold another review for the same
offence for up to 30 seconds while delivery is resolved. If permissions, the
worker session or the previous offence count changes, reopen the menu and
review the action again. If a delivery reports an unconfirmed result, check
`/history` and its audit reference before trying again. Blacklist is recorded
as a permanent account restriction and is revoked through `/unban` with an
audit reason.

The exact 0.4.20 Regional JAR passed 164 live checks on two
Folia 1.21.11 workers with Velocity, MultiRegionDX API 1.2 and LuckPerms.
The checks covered both menu styles, duplicate clicks, stale reviews, equal
staff rank, two permission changes, and escalation. PostgreSQL still held
the three confirmed preset records after both workers stopped.

### Local command delegation (0.4.19)

Use `/sudo <player> <command>` for visible, admitted players on the current
worker. Player staff need `essentialsdx.command.sudo` and strictly greater
moderation role power than the target. Worker console can issue approved
commands against its local targets.

Add primary EssentialsDX command labels to `allowed-sudo-commands` in
`modules/staff/config.yml`. The default allows `essentialsdx:ping`, which can
also be entered as `ping`. Set `[]` to disable dispatch. Regional delegation
uses primary EssentialsDX labels with explicit approval and excludes the
administration dispatcher and critical command roots.

The target's own permission, module switches and command rate and login
rules apply. Each request checks both worker sessions before dispatch. The
server log records actor and target identifiers, the command label and the
dispatch status. Command arguments stay out of EssentialsDX's audit and
command spy. Check the target's command feedback to verify its result.

The released Regional JAR passed 156 checks on two Folia 1.21.11
workers using Velocity and MultiRegionDX API 1.2. Live checks covered staff
access and rank, remote and disconnected targets, the command allowlist,
and successful dispatch using the target's own permissions.

### Shared jail (0.4.18)

Upgrade every worker before issuing jail restrictions. Use
`/jail <player> [reason] [--evidence notes]` to confine a visible online player
where they are. `/unjail <player> <audit reason>` releases them. Both commands
run on the target's current worker and use the existing moderation role,
rank, permanent-action and evidence rules.

Jail blocks walking and mounting while the moderation module is enabled.
Turning remains available, and chat follows its separate moderation policy.
Jail persists through reconnect and respawn. `/history` records the original
staff member, reason and evidence and retains the revocation audit.
A concurrent freeze stays effective when jail is revoked, and a jail
restriction continues after a freeze is lifted.

With `prevent-jailed-teleports: true` in `modules/moderation/config.yml`,
jail cancels pending EssentialsDX travel and blocks new managed transfers and
supported cancellable teleports. Set it to `false` on every worker to enable
travel while jailed. After a permitted transfer, the receiving worker keeps
the walking restriction. A separately active freeze can still block travel.
Restart the workers to apply the setting.

Already-routed restores complete before the receiving worker enforces jail.
An async local teleport already dispatched can finish on the tested worker
runtime. Privileged moves can still reposition a player when the platform
publishes no cancellable event or invokes no managed policy.

The released Regional JAR passed 152 checks on two Folia 1.21.11
workers with Velocity and MultiRegionDX API 1.2. The live jail checks covered
permissions, pending travel, border movement, rotation and chat, reconnect,
respawn, both release orders for overlapping jail and freeze, and audit
retention after both workers stopped.

### Shared movement freezes (0.4.17)

Upgrade all workers before issuing freezes. Staff can use
`/freeze <player> [reason] [--evidence notes]` and
`/unfreeze <player> <audit reason>` against a visible online player on their
current worker. Both commands need `essentialsdx.command.freeze` and their
respective action permission. The existing moderation policy controls rank,
authority to issue a permanent freeze, evidence, and revocation reasons.

A saved freeze pauses walking and EssentialsDX travel while the player can
look around and chat. MultiRegionDX restores incoming sessions on their
owning worker. The freeze persists through reconnect and respawn. Source
capture checks committed restrictions before writing a transfer snapshot.
Already-routed restores finish before the receiving worker enforces the freeze.
A local async teleport submitted before the freeze can finish on the pinned worker runtime.

`modules/moderation/config.yml` controls enforcement with
`prevent-frozen-movement` and the two command switches. Keep these settings
aligned across all workers and restart after changing them. The movement gate
also checks supported cancellable teleport events. Privileged vanilla moves
and third-party teleports outside those events or the MultiRegionDX policy
can still reposition a frozen player.

`/history` shows the original reason, issuing staff member, evidence, and
revocation audit. `/clearhistory` can archive resolved freezes and preserves
their underlying records.

The released Regional JAR passed 146 tests across two Folia 1.21.11
workers with Velocity and MultiRegionDX API 1.2. Live freeze checks covered
staff permissions, travel cancellation, walking at a worker boundary,
rotation and chat, reconnect, respawn, and audited unfreeze.

### Shared IP bans (0.4.16)

1. Update every worker and back up the shared EssentialsDX PostgreSQL database.
   Use authenticated Velocity modern forwarding, set the worker's
   `server.properties` option `online-mode=false`, and limit worker ports to
   connections from Velocity. Follow the [Velocity forwarding guide](https://docs.papermc.io/velocity/player-information-forwarding/)
   and the [PaperMC network security guide](https://docs.papermc.io/velocity/security/).
2. Require `player-data` under MultiRegionDX's `required-provider-capabilities`.
   This keeps EssentialsDX's policy in the worker startup eligibility check.
3. Set `features.shared-ip-bans: true` in `modules/multiregion/config.yml` on
   each worker, keep `modules/ipbans/config.yml` enabled, and restart each worker
   before using the commands. This feature starts off on Regional.

Use `/banip <online-player> <duration|permanent> <reason>`, for example
`/banip Player 1h Repeated combat automation`. The target must be visible on the
current worker. Ban creation checks a separate action permission, relative rank
and duration limits. Add `IP_BAN` to `evidence.required-types` in
`modules/moderation/policy.yml` to require `--evidence <notes>`.

Save the audit reference from the reply. From either worker's console, run
`/unbanip <ban-reference-UUID> <audit reason>`. Any account on the same connection
can be affected, including other households' accounts behind shared carrier NAT.
The target of an issued command is disconnected. Others already connected
are checked on their next transfer or login. A maintenance allowlist entry
leaves the address policy in force.

The database stores the issue and revocation separately from normal account
history. Back up the key in `edx_region_ip_ban_key` together with
`edx_region_ip_ban` and `edx_region_ip_ban_revocation`. Observed addresses are
stored as keyed fingerprints. Keep access to these tables and backups private.
Expiry uses the database clock. `modules/ipbans/config.yml` controls the
login message. It accepts the `<reference>` placeholder.

The released Regional JAR passed 141 checks across two Folia 1.21.11
workers with Velocity and MultiRegionDX API 1.2. The live IP tests covered
default-off behavior, cross-worker denial for a different account on the same
address, admission from another address, and audited console revocation.

### Network account bans (0.4.15)

Upgrade each participating worker and share the same PostgreSQL database.
Moderation must be enabled on workers that enforce account bans. Use
`/ban <player> [reason]` or `/tempban <player> <duration> [reason]` on a
visible online player on the current worker. The command and its action
permission are required, along with the existing rank, duration and evidence
checks. Add `--evidence <notes>` when policy requires it.

The ban and its audit commit together. The owning worker then requests the
player's disconnect. Fresh logins check the shared ban before entering.
Active bans also apply to operators and players on the maintenance allowlist.
Source transfer capture checks bans after queued player writes. MultiRegionDX
finishes an already-routed restore before the destination checks access.

Use `/unban <known IGN or full UUID> <audit reason>` from a worker console to
revoke an offline ban. In-game actions require a visible target on the same
worker. `/history` shows active, expired and revoked bans with the original
evidence and revocation reason. `/clearhistory` keeps the underlying audit
when archiving resolved restrictions.

The exact Regional JAR passed 132 native checks across two Folia 1.21.11
workers using MultiRegionDX API 1.2. The test verified kick, ban denial before
world entry on the last owning worker, expiry, shared ban history, and
offline revocation from the other worker.

### Shared chat mutes (0.4.14)

Staff can apply `/mute <player> [reason]`, `/tempmute <player> <duration> [reason]`
or `/unmute <player> <audit reason>` to a visible online player on their
current worker. The moderation policy controls rank, duration limits,
permanent actions and required evidence. Include `--evidence <notes>` on a
mute when required. The base command permission and its action permission
are both required. Target rank is checked on the target's Folia region.

Mutes, expiry and revocation records are shared in PostgreSQL. Muted players
cannot send public chat, including chat redirected by staff-chat toggle.
Private-message commands and explicit staff-chat commands retain their
separate behavior. A player arriving on a worker can chat after the worker
has verified their current restriction. The longest remaining mute governs
overlapping restrictions. A permanent mute continues until revoked.

`/history <player>` shows the reason, evidence, expiry and revocation
details. Only resolved mutes qualify for `/clearhistory`. The archive
preserves both the original punishment and the revocation audit.

The exact Regional JAR passed 124 live checks on two Folia 1.21.11 workers
with MultiRegionDX API 1.2. Native checks covered LuckPerms, temporary
expiry, chat delivery before and after mute, cross-worker enforcement,
and revocation and history on the destination worker.

### Network maintenance mode (0.4.13)

Upgrade every worker and use the same PostgreSQL database. Keep
`modules/maintenance/config.yml` enabled on each worker that should enforce
maintenance. It starts off on a new database. Changes use one durable policy
and audit trail across all workers. Existing Standalone SQLite policies remain
local to Standalone.

1. Use `/maintenance allow <IGN>` for staff and testers who should be able to
   join. Names are case-insensitive and can be saved before the player joins.
   A full UUID is supported when access should follow an account through a rename.
2. Use `/maintenance on <reason>`. A player needs an allowlist entry before
   enabling the mode. Console can change the mode without an entry. Players
   already connected stay online even when their names are absent from the list.
   The tested MultiRegionDX runtime also allows verified handoffs between workers.
3. Use `/maintenance status` or `/maintenance list` to check the mode and
   saved entries. Use `/maintenance remove <IGN>` to remove a saved entry or
   `/maintenance off` to reopen admission.

Grant `essentialsdx.command.maintenance` only to operators who manage network
access. OP status alone does not bypass login maintenance. Each worker can
also define emergency names or UUIDs in its own configuration. Keep those
files aligned. Changes to this Regional YAML require a worker restart.

Fresh non-exempt logins require a live PostgreSQL answer. When the login
check is busy or cannot reach the database, it asks reconnecting users to
retry. The read pool is separate from player-data writes. Each login sees
one committed policy snapshot. The switch leaves already admitted attempts
and connected sessions alone.

The exact 0.4.13 artifacts passed 1,720 automated tests and 116 native
checks over two Folia 1.21.11 workers with the baseline MultiRegionDX runtime.
The native maintenance checks covered new IGN entries, operator denial,
cross-worker propagation, an unlisted player's handoff during maintenance,
and reconnection after turning maintenance off.

### Shared reports and staff cases (0.4.12)

Players with `essentialsdx.command.report` can run `/report <player> <reason>`
against known accounts. The default limit is three successful reports per minute
per sender across all workers. Configure both values in
`modules/moderation/cases.yml` and use the same values across workers.

Staff with `essentialsdx.command.cases` can use `/cases` or `/reports` for the
shared inbox. The menu has Open, Closed and All filters and a paginated audit
trail. `essentialsdx.cases.manage` grants case edits. The case and its audit
entry commit together. An edit reviewed on one worker rejects a newer
revision saved on another worker. Private Dialog text forms open a separate
confirmation screen. Inventory menus offer a clickable case command.

Right-click a case card to review it. Left-click can visit a visible subject
on the same worker's managed Overworld with `essentialsdx.cases.teleport`.
When a subject cannot be reached, the menu opens their report details. Case
records use shared PostgreSQL. Standalone case databases remain separate.
Regional case Discord delivery and cross-worker case visits remain open.

Release verification covered 108 native checks on two Folia 1.21.11
workers with MultiRegionDX, Velocity, PostgreSQL and Redis. It exercised the
rolling rate limit across transfers, shared edits and audit, staff permission
denial, both input styles, and same-worker visits. Standalone also passed a
Folia startup, SQLite case-list and shutdown check.

### Regional spawn editing (0.4.11)

- Stand at the safe position you want to save, on a worker serving that
  destination in its managed Overworld. Run `/setspawn <destination-id>`
  and confirm the exact point within 60 seconds. The ID comes from
  `modules/multiregion/config.yml`. The regular point starts from the card's YAML
  coordinates. Once saved, the shared PostgreSQL point applies to the spawn menu,
  direct `/spawn`, spawn-mode `/hub`, and managed `/server` aliases.
- Use `/setfirstspawn <destination-id>` to save a separate welcome point.
  `/firstspawn <destination-id>` travels there. A destination without a first
  spawn shows its own setup message. When only one accessible card applies, its
  ID can be omitted.
- Grant the matching spawn command permission and the card's destination
  permission, if configured. Each edit checks worker authority, safe terrain,
  and the saved revision again before it commits. Upgrade workers together
  before changing shared points.
- Manual first-spawn travel is available. MultiRegionDX remains responsible
  for login, transfer arrival, and respawn placement.

The 0.4.11 artifact passed 95 live checks across two Folia 1.21.11 workers
with API 1.2, including separate regular and first spawn points, menu travel,
managed routing and clean-shutdown recovery checks. The automated suite had
1,694 passes and 1 skip.

### Regional moderation history and managed travel (0.4.10)

- `/warn <player> <reason>` issues an audited warning to an eligible player on
  this worker. Evidence supplied via `--evidence` stays in the audit record.
- `/history <player>` and `/warnings <player>` show paged records for known
  players from the shared database. Pending, aborted and uncertain attempts
  are labeled in history. Warnings shows delivered warning records.
- `/clearhistory <player> <audit reason>` previews archiving closed records
  for a live target whose rank can be checked on the current worker. Confirm
  the exact selection within 60 seconds. Grant both
  `essentialsdx.command.clearhistory` and `essentialsdx.punish.action.archive`.
  The original punishment records are preserved. `/history <player> all`
  also requires `essentialsdx.history.archived` and shows the archived audit.
- In `modules/hub/config.yml`, choose `mode: SPAWN` and set
  `regional-spawn-destination` to a configured destination ID. Or use
  `mode: WARP` with the shared warps module and `warp-name`. MultiRegionDX
  handles handoff and arrival.
- For `/server <alias>`, map the alias to a destination ID in
  `modules/network/config.yml` under `regional-destinations`. Each ID refers
  to a card in `modules/multiregion/config.yml`. MultiRegionDX selects the
  worker for that destination. Use `/essentialsdx:server <alias>` when the
  proxy owns the bare `/server` command. Arbitrary proxy backend names are
  outside this interface.

The exact 0.4.10 Regional artifact passed 90 live checks on two Folia
1.21.11 workers with API 1.2. Coverage included warnings, history across
workers, archived records, and both managed travel commands. The full
automated suite and focused retest passed 1,683 checks and skipped 1.

### Regional parity stage (0.4.9)

- `/nick`, `/realname`, `/namecolor` and `/glow` use the standalone
  permission and formatting rules. Nicknames and name colors are saved in
  PostgreSQL and reapplied on worker handoff. Real-name lookups and glow use
  the current worker. Glow follows the native worker session.
- `/tpaauto on` opts into same-worker `/tpa` on the baseline API 1.2 path.
  `/tpaauto off` revokes consent, and `/tpahere` always requires manual
  acceptance. Auto consent resets on disconnect, transfer and worker restart.
  With API 1.5 network travel enabled, accept each request with `/tpaccept`.
- `/kick` disconnects an authorized target on this worker. Staff rank, the
  command permission and the action permission are checked again before
  dispatch. The shared PostgreSQL record contains the reason, optional
  evidence and the dispatch outcome. A pending or uncertain record remains
  available for audit. In the legacy Velocity test the kick disconnected the
  player, and the proxy attempted fallback routing and replaced the kick text.
- `/essentials` and `/essentialsdx` also open the Regional `/edx` command.
  Workers now have `info`, `modules`, `integrations`, `regions` and `doctor`
  alongside existing diagnostics. `/edx doctor rtp <destination>` checks
  configuration and loaded-world metadata. `/edx doctor report` excludes
  passwords, webhook URLs and player records. Configuration edits still
  require a worker restart.

The exact 0.4.9 Regional artifact passed 82 live checks on two Folia
1.21.11 workers with API 1.2. The automated suite passed 1,669 checks and
skipped 1. API 1.5 runtime testing remains open.


### Regional settings and worker commands (0.4.8)

- `/settings` uses the shared PostgreSQL database in `modules/multiregion/config.yml`. Chat display,
  private messages, incoming teleport requests, announcements and visual
  preferences follow the player after a handoff. Keep the same settings
  configuration on each worker. Use `essentialsdx.command.settings` for access.
- `/stats` shows vanilla statistics on the current worker. Grant
  `essentialsdx.command.stats.others` for other visible players on that worker.
  The balance uses the shared Regional economy.
- `/balance`, `/pay`, `/eco`, and `/baltop` use one PostgreSQL balance ledger.
  Player name lookup uses the worker's online list and known offline players.
  Payment opt-outs are checked when the transaction runs.
- `/speed`, `/walkspeed`, and `/flyspeed` can persist in PostgreSQL with the
  standard speed settings enabled. Destination workers restore the saved speeds
  when MultiRegionDX activates the player's session.
- Item commands and portable workstations use the current worker's native
  inventory. Deferred handlers recheck worker authority before acting.
- Health, food, flight, god mode, inventory clearing, and game mode commands use
  the current worker. Portable ender chests and inventory views check live
  authority. Folia allows self views and restricts cross-player native views.
- `/msg`, `/reply`, `/ignore`, `/afk`, `/list`, `/help`, `/motd`, `/rules`,
  `/countdown` and `/announcement` are available on the worker.

- `/seen`, `/lastseen`, `/firstjoin` and `/playtime` use a shared PostgreSQL
  profile. Playtime counts time since tracking began on the Regional release.
  Active visits checkpoint in the background and at transfer capture. A crash
  before a checkpoint can leave recent time unrecorded. Remote players return
  the last saved timestamp. The online indicator applies to the current worker.
- `/staffchat` (`/sc`), `/socialspy`, `/commandspy` and `/inspect` use the
  current worker and recheck permissions and session ownership before delivery.
- `/edx debug`, `/edx permissions check` and `/edx reload preview` are available
  to authorized staff. Restart the worker to apply configuration edits. Configure
  `/restart` with the existing supervisor settings in the restart module.
- `/top`, `/jump` and `/back` use the managed Overworld and MultiRegionDX safety
  checks. Movement commands require the destination to resolve to this worker.
  `/back` remembers a successful local EssentialsDX journey for the current login.

The two-worker Folia 1.21.11 acceptance run passed 77 checks with
MultiRegionDX API 1.2, Velocity, PostgreSQL, Redis and LuckPerms. Coverage includes
cross-worker profile and settings records, shared balances, `/stats` for a
permitted target, worker inspection and staff chat, and `/back`. In the full
automated suite, 1,653 automated tests passed and 1 were skipped.

### Optional network travel with API 1.5

To stage API 1.5 in 0.4.3, set `network-travel.enabled: true` in
`modules/multiregion/config.yml` on every participating worker, then restart
the paired deployment. This requires a MultiRegionDX worker with private API
1.5 and `network.travel-api: true` in MultiRegionDX. Use one network TPA command
and listener integration per worker. Finish staging and deploy the matched
configuration across participating workers before allowing cross-worker requests.
Verify how the exact worker runtime handles an accepted request during plugin
disable or worker replacement. The SDK's default movement can run when no
listener claims a move, so rolling enablement needs a separate runtime check.

- `/tpa`, `/tpahere`, `/tpaccept`, `/tpdeny`, and `/tpcancel` use the SDK's
  network invitations. EssentialsDX records single-use recipient consent for
  the exact invitation and rechecks the mover before the countdown and SDK
  handoff. The SDK owns remote player resolution and transfer. Visibility is
  checked for players on the local worker. The API does not expose
  viewer-specific remote vanish or ignore policy to EssentialsDX.
- `/rtp` keeps the durable cooldown and uses the SDK to search the chosen
  region's terrain. Set `destinations.<id>.rtp.dimension` to `OVERWORLD`
  (the default), `NETHER` or `END`. The logical world, target region and
  coordinates must be valid in the chosen dimension. The RTP setting does not
  change spawn or saved home/warp location semantics.
- PostgreSQL still provides EssentialsDX's transfer receipts, cooldowns and
  consent. Database setup uses the hostname and certificate requirements below.
  The previously patched Network configuration's CA-only TLS setting needs to
  be changed to a certificate-matching hostname and `verify-full` for this build.
  An unavailable network service blocks its travel operation. Switching to
  legacy mode is an explicit configuration change and restart.

The API SDK supplies the compile contract. Actual network behavior also
depends on the corresponding worker runtime, proxy and shared infrastructure.
Run acceptance with that exact runtime and the same JAR on both workers before
replacing the separately patched Network build.

### Legacy mode and shared features

- `/rtp` opens lime/aqua region/world cards; `/rtp <destination-id>` also works.
  A target worker resolves its OWN terrain through an EssentialsDX-owned shared
  PostgreSQL queue. It checks logical region, worker identity, availability,
  loaded chunks, collision shapes, fluid hazards and border. It conservatively
  selects whole-number feet heights for the supplied runtime's final block check.
  Searches have bounded attempts/time and one native load/search per worker.
  Stuck native I/O holds admission and reports unhealthy; a timeout does not
  magically cancel I/O. No source worker generates or probes a remote world's copy.
- `/spawn` opens the corresponding regional menu; `/spawn <destination-id>` uses
  that card's explicit managed-world coordinates. Nether/End cards can be added
  independently. This does not implement independent local lobby-world placement.
- All movements, INCLUDING local destinations, use the approved TeleportService
  with safe-block checks enabled. Ownership is resolved at use time.
- Default five-second configurable countdown: TITLE, ACTION_BAR, CHAT or NONE.
  Movement, disconnect, permission changes, module/command restrictions and stale
  configuration cancel an action before SDK submission. The SDK then owns movement.
- `/tpa`, `/tpahere`, `/tpaccept`, `/tpdeny`, `/tpcancel`: same-backend requests,
  authoritative region labels, single-use consent, expiry and spam throttling.
  The landing point is captured on acceptance. A target that loses local
  authority or becomes hidden cancels the trip before handoff. With network travel
  disabled, this path uses the API 1.2 contract and routes requests on one worker.
- `/day`, `/night`, `/afternoon` use the existing time module and permissions.
- Optional shared homes: `/home`, `/homes`, `/sethome`, `/delhome` and
  `/renamehome`, including `/home set`, `/home delete|remove` and `/home rename`.
  The same logical home is visible from every worker. Saving, replacing,
  renaming and removing require a confirmation menu; successful feedback follows
  the database commit. Home travel uses the approved safe TeleportService.
- Existing command spam/crash/login protection is reused on the player's owner
  thread, controlled by `modules/antiabuse/config.yml`. Its async chat path is not
  activated by the regional worker. GUI clicks still have single-use travel admission.
- Optional shared warps: `/warp`, `/warps`, `/setwarp`, `/delwarp`. One global
  logical library, configurable menus/access, reviewed edits and live menu refresh
  after commits on any worker. Final warp revision and travel intent commit in
  one transaction before the SDK owns movement.
- `/edx` shows the worker's EssentialsDX build and MultiRegionDX API versions,
  health, active travel, TPA routing scope and shared home/warp provider states.
  The RTP and spawn counts describe configured destinations. Each trip checks
  destination availability when requested. Worker settings require a restart.

Menus paginate at nine spaced cards/page, with one/two-card views centred.
Labels, item icons, optional permission gates,
titles, descriptions, colours and text live in `modules/multiregion/`. Region IDs
and logical world IDs are configuration identifiers, not translated labels.
The menu file lists every feedback message under `messages`, with the supported
TPA placeholders explained above that section. Database failures and cooldowns
have distinct messages; players do not need to understand the storage design.

## Setup

1. Back up the existing EssentialsDX directory. Use disposable copied worlds first.
   The regional variant does NOT import, merge or write standalone player stores.
2. Install your MultiRegionDX runtime, configure owned chunks/world mappings and
   establish its tested transfer and readiness setup. MultiRegionDX remains
   responsible for entry routing, world replication and simulation isolation.
   It registers its real `player-data` contributor and, when explicitly enabled,
   the typed `homes.provider` and/or `warps.provider`. Other typed economy/spawn/RTP/TPA provider
   registrations are not yet exposed. Do not mark missing capabilities as
   supplied or remove genuine requirements simply to force readiness. Other
   required providers need real reviewed implementations before admission opens.
   The supplied unchanged beta5 control plane has a reproduced PostgreSQL JSONB
   boundary-hash serialization defect. The separately packaged
   `MultiRegionDX-ControlPlane-1.0.5-beta.5-boundary-hotfix.zip` corrects the serializer
   and updates its integrity manifest; use it with the unchanged matching beta5
   worker/proxy JARs for API 1.2. Preserve private data/hosting settings during
   a supervised update. Never disable boundary verification to work around it.
   The original beta5 archives remain preserved; the verification report records
   the hotfix checksum and its separate test scope.
3. Replace the normal EssentialsDX JAR with the regional variant. Its first startup
   writes defaults, then refuses activation while the regional module is OFF.
4. Edit `modules/multiregion/config.yml`: enable it, enter the exact worker ID,
   served region IDs and logical-to-Bukkit world folder mappings for this worker.
5. Use one dedicated shared EssentialsDX PostgreSQL database/role for every worker.
   This is separate from MultiRegionDX's private session/transfer database. Set
   the named password environment variable in the hosting panel. If the panel
   cannot set it, set `database.password-file: true` and put the password on one
   line in `modules/multiregion/database-password.txt`. A non-blank environment
   value takes precedence. Give only the server account and authorized
   administrators access to the file, and exclude it from support uploads.
   The default `verify-full` needs a trusted PostgreSQL CA and a
   `database.host` matching the certificate. `disable` is loopback-only.
   The schema bootstrap is serialized; queries and the four-connection pool are
   bounded. Budget four connections per worker across the fleet; large fleets
   need a reviewed database connection/archival plan. No YAML/SQLite fallback
   occurs after a database error.
6. Enable and customise example destination cards. Set their real owned-region
   IDs, logical world IDs, safe spawn points and RTP rectangles/feet-height ranges.
   Copy cards for EU/SA/other region + Overworld/Nether/End combinations. This is
   one card per region/world, not a guessed region or automatically enabled world.
   The legacy PostgreSQL RTP search samples chunk centres (block 8 of each chunk)
   to keep all collision/neighbour
   reads inside one owned chunk; rectangles must contain such centres. Prefer
   pregenerated terrain; generation defaults OFF and must be explicitly enabled.
   Spawn feet Y must be a whole number. Fractional surfaces are rejected before
   handoff by the regional worker: the supplied runtime's stricter final check may reject
   them after source freeze. Thin snow/lower-slab areas can produce no compatible
   candidate. Standalone collision/fractional support is unchanged. Widening this
   regional policy needs coordinated runtime acceptance tests, never disabling
   the SDK's final safe-block check.
7. Restart workers and grant the travel permissions through LuckPerms. Ordinary
   players have no default grants. Test denied/allowed cards, offline workers,
   bounds, expiry, movement and reconnects before inviting players.

## Enable shared regional homes (0.4.1)

Set `modules/multiregion/config.yml:features.shared-homes: true` and
`modules/homes/config.yml:enabled: true` on every participating worker, then
restart them. Leave the feature OFF if another reviewed provider owns homes.
EssentialsDX registers a real typed homes provider only while this feature is
enabled; configure MultiRegionDX's required `homes` capability accordingly. If
MultiRegionDX selects a different homes provider, EssentialsDX refuses its own
home edits/travel rather than splitting a player's homes across stores.

All workers must use the same dedicated EssentialsDX PostgreSQL database. The
new `edx_region_home`, `edx_region_home_edit` and `edx_region_home_schema` tables
share the existing bounded pool and player-write FIFO. Their schema is separate
from MultiRegionDX's private tables. An unsupported schema version refuses
activation. There is no automatic import from standalone `locations.yml`; keep
the original data and backups until a reviewed migration is available.

The existing `modules/homes/menu.yml` controls the beds, dyes, titles, descriptions,
textures and slots. Five bed/dye pairs are shown by default. Higher allowances
add pairs/pages without cramming controls together. Left-click a saved bed to
travel. Use its dye to review removal or right-click the saved entry for
options. With `gui.style: DIALOG`, select the saved home to open its options.
**Change Icon** shows shortcut items and a search for any Minecraft item by
name. The item selection saves to the shared home. Grant `essentialsdx.homes.icon`
alongside dashboard access and use the same `home-icons` policy on every
worker. The full picker is documented in [Homes dashboard](HOMES.md).
Rename with `/renamehome OLD NEW` (or `/home rename OLD NEW`), then confirm.
Names use 1–24 letters, digits, underscores or hyphens and are stored lowercase.
Set `open-menu-when-no-name: false` for the text-list behavior: `/home` travels
when exactly one home exists, and `/homes` lists names.

Grant `essentialsdx.command.home` for browsing/travel, `.sethome` for saving,
`.delhome` for removal and `.renamehome` for renaming (each starts with
`essentialsdx.command.`). Limits reuse `config.yml:homes.default-limit`,
`homes.maximum-configurable-limit` and `essentialsdx.homes.limit.NUMBER`.
`essentialsdx.homes.unlimited` allows at most 1,000 shared homes per player as a
bounded storage guard. Saved homes remain visible after a later limit reduction.

Only mapped managed worlds are accepted. `modules/homes/config.yml:disabled-worlds`
can list physical folder names or logical world IDs. Stand on a solid whole-height block
to save; fractional feet heights are refused because
the supplied runtime's final safety check is stricter. Travel uses the regional
common countdown and exact safe point, not standalone nearby-location recovery.

## Enable shared regional warps (0.4.2)

Enable `modules/multiregion/config.yml:features.shared-warps` and the Warps module
on every worker, then restart. Configure MultiRegionDX's required `warps` capability
only after enabling this real provider. As with homes, another selected provider
puts EssentialsDX's warp commands in standby. Never run both EssentialsDX variants.

Use the same dedicated EssentialsDX PostgreSQL database on all workers. The new
`edx_region_warp`, `edx_region_warp_edit` and `edx_region_warp_meta` tables store
logical points, immutable staff-edit receipts, schema version and change sequence.
They share the existing bounded pool and capture/write queue. No standalone YAML
warps are imported. The bounded shared library holds at most 1,000 warps.

Stand at a mapped managed-world location, run `/setwarp shop`, review the exact
coordinates and click green to save. `/delwarp shop` opens a red removal review.
Both confirmation screens are single-use and recheck their action permission.
Different staff can edit concurrently; a confirmation based on a replaced or
deleted/recreated warp fails without overwriting the newer point. Receipts commit
with each change, and a failed receipt rolls back the whole edit.

The existing `modules/warps/menu.yml` controls size, spacing, icons, textures,
titles, descriptions, ordering, destination permissions and confirmations.
`show-unlisted: true` displays new saved names automatically. With `false`, add a
`destinations.NAME` section for each desired card. `hide-locked` controls grey-card
visibility; destination permissions still apply to typed `/warp NAME` and during
the countdown. Regular tab suggestions obey discovery/access policy; privileged
staff deletion suggestions include all saved names. `/warps` takes no name.

Each worker checks one revision per second, regardless of open-player count.
Committed changes refresh only currently open warp menus on their owners, without
replacing another inventory or adding an entity scan. A database outage pauses
new warp admission. A backwards change sequence requires a worker restart after
the database restore; it is not silently accepted. Refreshes add no menu-open sound.

Warp travel uses the regional common countdown and exact SDK safety, including
the whole-height surface restriction. Its final revision check and durable
submission are atomic; an edit committed after admission cannot retroactively
undo a teleport already handed to the SDK. There are no refunds, item charges or
automatic retries. Back up data and test your destination access before opening.

## Durability and transfer rules

Player writes and capture share one bounded FIFO stripe per player. The SDK freezes
source authority before capture, so later source writes are refused; capture drains
earlier admitted writes. Every player mutation atomically locks/adopts its own
EssentialsDX fence, rejects lower tokens/equal-token wrong sessions, and writes the
operation with an immutable UUID in the same SQL transaction. Restore validates a
40-byte versioned marker, fences and deduplicates its transfer in one transaction.
No shared home/balance/cooldown/profile is overwritten from a player snapshot.
Home edits lock/adopt the same authority row and commit their immutable edit
receipt together with the change. Repeating an edit UUID returns its original
result; stale confirmations cannot overwrite a renamed or deleted/recreated home.
The home revision is rechecked before travel submission. Moving or changing the
home while a countdown is pending cancels that request.

The shared RTP cooldown is reserved BEFORE travel. Failed/cancelled/ambiguous
requests retain it for its configured duration. There are no money/item charges
or automatic teleport retries in the regional worker. A `SUBMITTED` row is an attempt,
not proof of arrival. `TRANSFER_STARTED` is displayed as a handoff; the source
does not claim completion or write with frozen authority. Ambiguous submissions
remain auditable. Do not blindly replay them or delete records to retry a transfer.
The operation, restore, home-edit and warp-edit tables have no automatic retention job: review
retention/archiving with your database administrator as volume grows.

## Remaining standalone features on workers

The 0.4.27 descriptor registers 122 primary commands. The administration
command uses `/edx` as its primary label and accepts `/essentialsdx` as an alias.
Shared kit command rewards, in-game editing and remote spectator attachment
remain open.
Regional 0.4.27 adds durable `/vanish` for the matching worker and Velocity
add-on deployment. [Network vanish setup](#network-vanish-0427)

Owner setup, live reload, signs, and feature-level parity for shared commands
also remain open. Regional economy uses the built-in database. Deploy one
EssentialsDX variant per server.

Cross-backend TPA through API 1.5 needs acceptance on the matching worker
runtime. MultiRegionDX owns worker arrival and player restoration. The
standalone automatic join and respawn handler remains unavailable on workers.

The [shared-warps verification](DEVELOPMENT_VERIFICATION_2026-11-04_REGIONAL_WARPS.md)
records the exact-artifact changed-path results and retained failed attempts;
the [earlier homes checkpoint](DEVELOPMENT_VERIFICATION_2026-11-04_REGIONAL_HOMES.md)
keeps its original scope. These are not complete network qualifications.
The requested full platform/version/feature matrix, transfer-crash and sustained
load acceptance, actual-host restart and rendered visual/audio review remain
separate unfinished work. API mocks, unit tests and standalone native tests are
not proof that a real cross-region transfer completed.
