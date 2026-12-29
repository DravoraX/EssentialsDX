# Configuration guide

See [RTP and teleport upgrade](RTP_TELEPORT_UPGRADE.md) for five-second title timers,
per-feature countdown overrides, global RTP search limits and admin-menu edit recovery.

See [economy and presentation upgrade](PRESENTATION_UPGRADE.md) for the new
leaderboard, independent announcement intervals, staff titles, countdown module,
and paginated setup module picker.

## Kits, Signs and Discord module folders

New feature files are grouped rather than added to the top-level configuration directory:

```text
modules/
  kits/
    config.yml       # enable/commands, overflow limits, rank boosts
    definitions.yml  # per-kit access, captured items, tiers, prices and cooldowns
    menu.yml         # player collection, cards, preview and confirmation labels
    editor.yml       # copy editor labels and adjustment steps
    messages.yml     # kit feedback and recovery messages
    data/            # local transactional SQLite state; never hand-edit as YAML
  signs/
    config.yml       # allowed sign buttons, protections, labels and feedback
  discord/
    config.yml       # optional outbound webhook, privacy and bounded delivery
```

Read [Kits](KITS.md), [Signs](SIGNS.md) and [Discord](DISCORD.md) for complete examples. New module resources are installed on startup and include banners and explanatory comments. Top-level `config.yml`, `messages.yml`, `appearance.yml`, `storage.yml`, `regions.yml` and `integrations.yml` remain shared cross-module settings; moving them would break existing server layouts. `plugin.yml` must remain in the JAR root for Bukkit. No arbitrary loose feature files are required for these modules.

EssentialsDX generates one small folder per feature. Files are loaded into memory at startup and `/edx reload`; command hot paths do not parse YAML. Bundled defaults supply new settings without overwriting existing customization. Existing enumerated collections such as help categories remain owner-controlled; a new bundled category is not automatically inserted into an existing category list. Every packaged configuration YAML resource has an EssentialsDX header and inline explanations. `/edx doctor` reports invalid booleans, ranges, modes, RTP profiles, sell prices, announcement entries, punishment definitions, menu sizes, appearance settings, workstation settings, storage paths, and an unsafe moderation hash salt.

## Reviewed configuration changes and owner setup

Players use `/edx reload` to validate all managed files and open a review GUI. Click the green Apply block to
commit, or the red Cancel block to preserve the running settings. Malformed YAML and invalid settings open an
error GUI naming the file/problem while preserving the active snapshot. Fix the file and click Check Again.
Each owner has an independent, single-use GUI review, admitted within 60 seconds; a runtime change or disk edit
requires a fresh review. Player `preview` and `confirm` forms open the same GUI and cannot bypass review.
Console retains `/edx reload preview`, then `/edx reload confirm` for its current reviewed candidate.
Values such as database passwords are not included in the change preview. Last-good snapshots are backed up as
verified ZIPs before applying changes. This is runtime snapshot atomicity, not a filesystem-wide atomic multi-file commit.

Storage, integrations, region-provider settings, economy mode/precision/starting/maximum balances, TPA expiry and
the vanish-particle interval require a full restart. Announcement intervals now apply on reload.
Saved startup-only changes remain on disk while the current runtime value stays active.
Do not use Bukkit `/reload` to change plugin code or database connections.

`/edx setup` uses `modules/core/setup.yml`: select regular/first spawns, returning-player placement, existing RTP
profiles and loaded worlds, economy mode, module switches, small caps, sounds and palette. Closing discards the draft;
the review screen must be confirmed before writing. Stale drafts are rejected. Reviewed configuration files and
captured spawns now share a local recovery journal: startup rolls back uncommitted groups or finishes committed
groups before loading settings. Conflicting external edits stop recovery rather than being overwritten. If a save
is not confirmed, stop, back up the whole plugin folder including `recovery/`, then restart; never delete or publicly
upload the journal. Changed location-storage paths require restart before changing spawns through the wizard.
See [interrupted configuration saves](STORAGE_RECOVERY.md#interrupted-configuration-and-setup-saves) for limits.

LuckPerms templates are a separate review. They only create new `edx-` groups, refuse existing groups, and never
assign players. Owners must still assign the reviewed groups deliberately. For punishment roles and evidence,
see `modules/moderation/policy.yml` and the complete [permissions guide](PERMISSIONS.md).

## Universal module controls

Warps in 0.3.3: `modules/warps/menu.yml` destination permissions/enabled switches
and `show-unlisted` also filter regular `/warp` completion. Staff `/delwarp`
completion keeps all saved names behind its separate command permission. Successful
bulk imports refresh open menus after commit; previews/failed or warp-free imports
do not. See the [owner workflow examples](OWNER_WORKFLOWS_0_3_2.md).

Every `modules/<feature>/config.yml` starts with:

```yaml
enabled: true
commands:
  example: true
```

`enabled` gates the whole module. Each `commands.<label>` switch gates only that command. The `/edx admin` GUI writes the module-level switch atomically; detailed command and behavior settings remain in the feature file. A command also needs its permission from `plugin.yml`. All EssentialsDX commands default to operators only; normal players need explicit grants described in [PERMISSIONS.md](PERMISSIONS.md).

## Core files

| File | Purpose |
|---|---|
| `config.yml` | Schema, server name, menu style and dialog layout, startup banner, home limits, and `/near` radius |
| `messages.yml` | Shared MiniMessage output and sound keys (menu templates also live beside each module) |
| `appearance.yml` | Global small-caps typography, red/orange/lime/green semantic palette, sound enable switch and volume multiplier |
| `storage.yml` | Local YAML paths and optional SQLite/PostgreSQL built-in economy; see [storage/recovery](STORAGE_RECOVERY.md) |
| `integrations.yml` | PlaceholderAPI and MultiRegionDX provider mode |
| `regions.yml` | Reserved region definitions for a registered external provider |
| `plugin.yml` | Packaged command metadata and permission defaults; edit permissions in LuckPerms, not inside the JAR |

All player-controlled placeholders—such as `<player>`, `<message>`, and `<reason>`—are inserted as components, not reparsed as MiniMessage. Formatting permissions are explicit for item names, nicknames, and nickname placeholders.

`typography.small-caps: true` styles authored player text throughout messages, action bars, and menus. Dynamic values and actionable command/URL text keep their spelling. Set it to `false` for conventional body text; headings already authored in small caps remain styled. `console-small-caps` defaults to false for host-console compatibility. Color aliases `<red>`, `<green>`, `<orange>`, `<lime>`, and `<muted>` follow the global palette; explicit hex gradients still follow their own file. Set `sounds.enabled: false` or `sounds.volume-multiplier: 0` to silence plugin feedback without editing every menu.

## Travel modules

### `modules/teleport/`

- `config.yml`: shared delay, movement cancellation, safety validation, TPA expiry, and TPA command switches.
- `tpa-menu.yml`: player selector and pending-request GUI. Left click accepts a pending request; right click denies it.

### `modules/homes/` and `modules/warps/`

Each folder contains `config.yml` and `menu.yml`. Configure whether a no-name command opens its GUI, all entry/nav materials, MiniMessage names/lore, filler, size, and close control. Home creation also honors the world denylist and permission-based limits. The homes menu file also owns per-home icon choices. See [home icon setup](HOMES.md#choose-a-home-icon).

### `modules/rtp/`

- `config.yml`: global radius/attempt/cooldown fallbacks, default destination, selector toggle, confirmation toggle, and `/rtp` switch.
- `worlds.yml`: one independently enabled profile per Overworld/Nether/End/custom world. Each profile defines exact Bukkit world name, permission, selector icon/slot/lore, horizontal radius, vertical search range, attempt cap, and cooldown.
- `menu.yml`: configurable world selector, unavailable state, per-world facts, explicit confirmation screen, navigation, materials, names, lore, and slots.

`/rtp` opens the selector when enabled. `/rtp nether` opens that profile's confirmation; `/rtp nether confirm` starts it directly. To add a resource world, copy one complete `destinations` profile in `worlds.yml`, give it a unique key, set its exact loaded Bukkit world name, choose a free slot, and reload.

Paper’s asynchronous chunk API is used when available. Candidate generation and attempt counts are bounded. Destination-region terrain and hazard checks run before teleport. Spigot, which lacks that API, performs its compatibility fallback on the main scheduler.

### `modules/spawn/`, `modules/hub/`, and `modules/network/`

- Spawn controls `/spawn`, `/setspawn`, `/firstspawn`, and `/setfirstspawn`. New players can use the first-spawn location with optional regular-spawn fallback. Returning players choose `KEEP_LOCATION`, `SPAWN`, or `FIRST_SPAWN` plus a configurable one-to-100-tick join placement delay.
- Hub mode is `SPAWN`, `WARP`, or `PROXY`, with the target warp/backend beside it.
- Network controls `/server`, an allowed backend list, and whether arbitrary backend names are permitted. Keep `allow-any-server: false` on public networks.

## Player and presentation modules

| Folder | Important settings |
|---|---|
| `player/` | Profile commands, vanished-player list policy, the player guide in `player-help-menu.yml`, the admin catalog in `help-menu.yml`, MOTD, and `rules.yml` |
| `settings/` | Personal options, their defaults, and per-screen menu styling |
| `stats/` | Standalone `/stats` fields, order, item materials, labels and formatting |
| `nicknames/` | Visible length plus MiniMessage, RGB, gradient, legacy color, and PlaceholderAPI policy |
| `afk/` | Automatic timeout and activity sources: movement, chat, commands, inventory, blocks |
| `joinquit/` | Join/quit/first-join text, silent permission, sound, particle, tutorial, welcome toggle, and `welcome-menu.yml` |
| `announcements/` | `config.yml` owns one global interval; `content.yml` owns permission-scoped groups and per-entry `CHAT`, `TITLE`, or `ACTION_BAR` presentation |
| `vanish/` | visibility, silent lifecycle, interaction prevention, action-bar indicator, and optional particles |

First join onboarding only opens for a new player. Nicknames and first/last seen/playtime survive restart in the profiles file. AFK, spy, god, and active vanish toggles are intentionally session state.

Announcements are not limited to one line. A `CHAT` entry uses a YAML `lines:` list and sends each list item as a separate line, so Discord adverts can have a border, heading, description, and clickable invite. A different entry in the same group can use `mode: TITLE` with its own title, subtitle, timings, and sound.

### Player statistics

`/stats` shows the player's own figures on standalone servers. Grant
`essentialsdx.command.stats` to players who should see the panel. For example,
`/lp group default permission set essentialsdx.command.stats true` grants it to
the default LuckPerms group.

Grant `essentialsdx.command.stats.others` to use `/stats <player>`
for a visible online player. Use their exact Minecraft name. Viewing their
balance also requires `essentialsdx.command.balance.others`. Otherwise
the balance row shows the configured private value.

In `modules/stats/config.yml`, the `enabled` switch controls the module and
`commands.stats` controls its command. Set `fields` to the desired order.

```yaml
fields: [money, kills, deaths, playtime]
```

Optional fields are `mob-kills` and `distance-walked`. Remove any field to hide
it, or use `fields: []` for a profile panel without metrics. Kills means player
kills. Minecraft statistics come from the current server. Balance uses the
active economy provider. If it is disabled or unavailable, the other metrics
still display.

In `modules/stats/menu.yml`, change the title, head display, item materials,
labels, lore, and unavailable or private text. Use `<player>` for the name of
the player being viewed and `<value>` for the metric in its item name or lore.
Both menu styles read the same fields.

## Economy and item modules

### `modules/economy/`

- `config.yml` `mode`: `AUTO` prefers an external Vault/VaultUnlocked provider; `BUILTIN` always uses EssentialsDX balances.
- Currency labels/symbol, decimal places, starting and maximum balances.
- Minimum payment and large-payment confirmation threshold.
- Bounded leaderboard size.
- `selling.price-source`: `ESSENTIALSDX` reads explicit values from `sell-prices.yml`; `DISABLED` turns off EssentialsDX item selling. To give another plugin the unqualified `/sell` label, also configure server command ownership or disable the conflicting plugin command as described by your server platform. Vault supplies balance transactions, not item prices.
- `selling.open-menu-on-sell`: true makes `/sell` open `sell-menu.yml`; `/sell hand` always requests the direct held-item path.
- `selling.sellall-enabled` and `protect-custom-items` independently control bulk sales and protection for named, enchanted, damaged, lore-bearing, modelled, or plugin-tagged items.
- `sell-menu.yml`: title and confirmation button appearance. The menu uses a double chest with a single button in the bottom-right. Closing the chest or clicking that button submits the selected stacks. Click a selected stack in the chest to remove it before submitting. YAML/external providers credit before removal; SQL uses durable intent and a native inventory checkpoint before idempotent credit. See [recovery boundaries](STORAGE_RECOVERY.md).

### `modules/worth/config.yml`

Install [PacketEvents 2.15.1 for Spigot](https://modrinth.com/plugin/packetevents/version/qayhOCO2) in the plugins directory of each Minecraft server that should display Worth. This is the Bukkit server dependency for Paper, Folia, Purpur and Spigot. The display supports Java Edition clients and servers on 1.21.5 or newer. Worth works independently of the Economy module, EssentialsDX sell commands and Regional shared sales.

Edit the material prices under `prices`. Each amount prices one item and overrides the same material in `modules/economy/sell-prices.yml`. EssentialsDX sell commands use the same table when they are enabled. If another plugin handles sales, set its prices here for the tooltip. Use zero to remove a material from the table. With an empty Worth price mapping, the existing sale prices apply.

```yaml
enabled: true
lore: "Worth: <value>"
prices:
  DIAMOND_PICKAXE: 30.00
  DIRT: 30.00
```

With the default currency, a plain diamond pickaxe shows `Worth: $30.00` and a stack of two dirt shows `Worth: $60.00`. The optional `<amount>` placeholder shows the stack count. The display uses the sale's decimal precision and skips items excluded by the economy's custom-item protection. Set `enabled: false` to hide the tooltip while keeping the configured sale prices. Apply edits with the EssentialsDX configuration reload.

### `modules/items/config.yml`

Contains command switches, maximum give amount, unsafe-enchantment policy, repair-all policy, and item name/lore length limits. Unsafe enchantments require both the setting and `essentialsdx.command.enchant.unsafe`.

### `modules/utility/config.yml`

Alongside player utilities, the `restart` section controls the confirmation window, countdown, and broadcast line. Unqualified `/restart` is deliberately routed through EssentialsDX even on Paper/Folia, whose built-in command uses the same label. After confirmation EssentialsDX calls the server's native restart mechanism; the host still needs its normal startup script/panel restart policy.

### `modules/workstations/config.yml`

Portable native crafting, anvil, grindstone, smithing, loom, and enchanting screens share this dedicated module. Each canonical command has a `commands.<label>` switch and a `stations.<label>` section with `enabled` and a MiniMessage title. `disabled-worlds` contains exact Bukkit world names, not dimension names or display titles. `show-opening-message` controls chat feedback; `messages.yml` owns the `workstation-open` sound key.

For example, to allow crafting but disable portable anvils, keep `enabled: true`, set `commands.anvil: false`, and grant `essentialsdx.command.workbench` to the desired LuckPerms group. `/craft` and `/craftingtable` share the `workbench` switch and node. `/smithing` shares `smithingtable`, and `/enchanttable` shares `enchantingtable`. `/enchant` is still an item-editing command, not a table menu.

These are server-native workstations, not decorative chest inventories: recipes, XP/lapis/material costs, and input returns remain Minecraft-managed. No block is placed and the plugin does not load a chunk to open one. Virtual enchanting follows the server's virtual-menu power rules, not a placed bookshelf arrangement. Native slots/textures cannot be redesigned through YAML; a client resource pack would be needed for custom textures.

## Moderation and staff modules

### `modules/moderation/config.yml`

Set a private `ip-hash-salt` of at least 16 characters before production. Each `punishments.<id>` defines its category, enforcement type, duration (`30m`, `2h`, `7d`, `permanent`), icon, small-caps display name, and plain-language description. Removing an entry removes it from the menu without deleting history.

`punish-menu.yml` configures a progressive three-step category → violation → confirmation flow, target head, instruction item, spacious reason slots, materials, lore, and navigation. Category and individual-preset permissions are configurable. The bundled BLACKLIST and ADMIN categories require `essentialsdx.punish.admin`.

`history-menu.yml` configures `/history` and `/warnings`: target summary, eight deliberately separated record blocks per page, status materials, staff/date/reason/duration/end/evidence lore, pagination, empty state, and an optional shortened IP-hash line. Console uses the complete text fallback instead.

### `modules/ipbans/config.yml`

Controls the module, both command switches, and the login message's
`<reference>` placeholder. Standalone stores policy in its local SQLite ledger.
Regional workers share PostgreSQL when `features.shared-ip-bans` is enabled.
See the [Regional IP ban setup](MULTIREGION.md#shared-ip-bans-0416) for forwarding,
permissions, restart steps, and database backups.

### `modules/staff/config.yml`

Controls staff chat, social spy, command spy, sudo, spectate, and inspect. `/sudo` uses the target player's permissions. Set `allowed-sudo-commands` to the exact lowercase namespaced commands safe for your staff to delegate. The bundled allowance is `essentialsdx:ping`, and `[]` blocks every dispatch. Unqualified labels resolve in the EssentialsDX namespace. The critical root blocks and `blocked-sudo-commands` still apply to allowed labels. Command spy redacts private-message arguments. Social spy observes delivered messages with its separate permission.

### `modules/antiabuse/config.yml`

Every rate rule has a rolling `window-seconds` and `maximum`, with a concrete example in the file. TPA and MSG limits have independent toggles. Repeat detection stores only the small configured sequence per player. Advertising detection targets domains/links and has a bypass permission. Login protection temporarily blocks only the configured information-probe prefixes while other login/authentication commands continue to work. `blocked-commands` uses normalized prefixes. Runtime maps are cleared on quit.

This layer does not inspect raw network packets. ProtocolLib can coexist as a soft integration, but packet-specific rules require a separately verified adapter.

## GUI files

The global `gui.style` setting in `config.yml` controls how menus open. See
[choose a menu style](VISUAL_STYLE.md#choose-a-menu-style) for dialog sizing,
inventory fallback and menus that handle items. The module files still own
the menu content and inventory layout.

- `modules/core/admin-menu.yml`
- `modules/homes/menu.yml`
- `modules/warps/menu.yml`
- `modules/rtp/menu.yml`
- `modules/teleport/tpa-menu.yml`
- `modules/economy/sell-menu.yml`
- `modules/moderation/punish-menu.yml`
- `modules/moderation/history-menu.yml`
- `modules/joinquit/welcome-menu.yml`
- `modules/player/player-help-menu.yml`
- `modules/player/help-menu.yml`
- `modules/kits/menu.yml` and `modules/kits/editor.yml`
- `modules/stats/menu.yml`

Where a size setting is exposed, sizes generally use 27, 36, 45, or 54 slots. The paired homes dashboard needs at least 36; see [homes configuration](HOMES.md). The kit browser has a configurable size and centered or explicit content slots; kit preview/editor screens remain 54 slots. YAML exposes the documented labels, card lore, titles and editor increments; some internal captions and control materials remain fixed. The configuration validator rejects invalid materials in validated menu fields; renderer fallbacks are defensive and are not a way to bypass validation. Read-only plugin inventories cancel clicks and drags before actions execute; the sell inventory allows placement only into explicit deposit slots and returns unsold contents on close. An in-flight SQL sale is frozen until its durable outcome is resolved. New menus use configurable heading/body/action colors: red/white headings, gray explanation, green actions and red destructive controls. Existing orange/lime aliases remain supported. Labels accompany colors so state is never color-only.

Setup captures a validated disk snapshot on opening. Earlier unapplied YAML edits appear by path in its review and are applied together with the wizard draft; their secret values are not shown. An edit made after opening invalidates confirmation. Reopen `/edx setup` to review the new files. Startup-only values are still held until a full restart. The GUI never silently applies malformed files or removes these conflict checks.

Sell-menu buttons reserve distinct slots, even if configured on top of one another. Out-of-range deposit slots and overlaps with buttons are removed; an empty deposit layout falls back to safe inner slots for the selected size. Shift-click, double-click collection, number keys, off-hand swaps, and creative middle-click cloning are blocked in both inventories. Normal item placement and dragging remain available. A sale rechecks permissions and module/command switches before settlement, then locks the session while closing on the next entity tick.

## Upgrade and reload behavior

Legacy files such as `modules/homes.yml` and `menus/homes.yml` are copied into the new feature folders on first upgrade. The old files remain untouched. New feature files such as RTP worlds, sell prices/menu, announcement content, punishment history, and help menu are generated when missing. `/edx reload` refreshes messages, menus, validation, module switches, and settings read per operation. Scheduler intervals, storage filenames, provider selection, and the constructed TPA expiry service require a restart.

Workbench now belongs to `workstations`, not `utility`. Move an old `modules/utility/config.yml` `commands.workbench: false` setting into `modules/workstations/config.yml`; disabling the utility module no longer disables workstations. Existing role grants remain unchanged, but previously implicit public command access is now denied until explicitly granted.

Existing message prefixes, menu titles, and category lists are preserved. To adopt the entire new default visual layout, back up the specific customized YAML before replacing it with the bundled version, or review the appearance preset in `/edx setup`. Alternatively merge only the desired settings: copy `categories.workstations` and/or `categories.kits` from the bundled `modules/player/help-menu.yml` into your existing help file and choose free slots. Kits uses slot 38 by default; verify that your custom layout has not occupied it. Open `/edx reload` and click green Apply after reviewing. This adds the guides without replacing other categories. New installations receive both automatically. See [owner workflows](OWNER_WORKFLOWS_0_3_2.md) for module saving, name-based maintenance and live warp menus.

The module control panel shows the supported modules in each build. `modules/core/admin-menu.yml` controls preferred `module-slots`; choose valid free positions that do not overlap header/footer controls. Shorter custom lists use safe fallback positions, and compact menus paginate, so no module becomes inaccessible merely because an older layout had fewer positions. Setup uses its own spaced eight-card module pages, with Review & Save available on every page.


## Player guide and admin catalog

Players use `/help` to browse topics and `/help travel` to open one directly. Edit `modules/player/player-help-menu.yml` to change the guide. The GUI and chat use the same topics and instructions. Set `help-gui: false` in `modules/player/config.yml` for a chat guide.

The existing `modules/player/help-menu.yml` now serves `/admin help` and keeps the categories you configured there. The `all-commands` topic lists registered commands available to the viewer. Set `admin-help-gui: false` in the player config to use chat, or `include-command-index: false` in the admin catalog config to hide that topic. Grant `essentialsdx.admin.help` to staff who should see the catalog. `/edx help` still provides administration and diagnostics help.

Add an entry under `categories.<topic>.entries` to document a command from another plugin. The bundled Economy topic includes a disabled shop example you can enable. Use `external: true` for plugin or proxy commands and set `permission` when the entry should only appear for players with that permission.

```yaml
shop:
  enabled: true
  external: true
  permission: shop.use
  name: "<aqua>Shop</aqua>"
  material: GOLD_INGOT
  command: /shop
  lore:
    - "<body>Buy and sell at the server shop.</body>"
```

Each topic and entry accepts `enabled` and `permission`. The `command` field is optional for general instructions. Command examples are displayed as text and players choose when to run them. After editing, apply the changes with `/edx reload`.
