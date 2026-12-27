# EssentialsDX · Lime + Aqua

Version 0.3 uses lime for the primary action and aqua/baby blue for navigation
and headings. Small-caps authored text remains enabled; names, commands, prices,
dates, reasons and other dynamic values keep their original spelling.

Both styles use Minecraft's own frames and fonts. No resource pack is required.
Inventory titles use Minecraft's neutral text on its light-grey frame.
Colour and bold emphasis are used in hover text. Dialog headings, labels and body text use regular small caps. Typed inputs and player names retain their spelling.

## Choose a menu style

Set the server-wide style in `plugins/EssentialsDX/config.yml`.

```yaml
gui:
  style: DIALOG
  dialog:
    rows-per-page: 8
    columns: 1
```

- **INVENTORY** is the default chest layout. Hover over items for details and
  use the mouse buttons described on the item.
- **DIALOG** uses neutral text, native buttons, and Minecraft item sprites.
  For example, RTP uses a grass block, netherrack, and End stone. Saved homes
  each have one travel button. **Edit Homes** opens a separate saved-home picker.
  In the chest layout, left-click a saved home to travel and right-click to edit it.
- Builds without a supported native dialog API use the owner's inventory layout.
- Menus that handle real items open their normal slots directly. These include
  selling, kit editing, inventory inspection, ender chests, and workstations.

Set `rows-per-page` to 4–12 for fewer or more entries per page and `columns`
to 1 or 2. A single column and shorter pages can help with a large client GUI
scale. Labels and items are still configured in each module's YAML.

On standalone servers, validate and apply changes through `/edx reload`, then
reopen the menu. On regional workers, update the file on each participating
worker and restart it.

## Override a screen in either style

Start with the relevant module menu file for layouts, icons, confirmation copy,
placeholders, and permission-based entries. The screen overrides below are optional.
Slot numbers are zero-based inventory slots, including in dialog mode. Changing a
label or tooltip changes presentation only. The action in that slot stays bound to
the module's existing behavior and permissions.

```yaml
gui:
  style: INVENTORY
  menus:
    rtp:
      style: DIALOG
      inventory:
        title: "Random teleport"
        slots:
          "20":
            label: "<aqua>Overworld</aqua>"
      dialog:
        title: "Choose a world"
        rows-per-page: 8
        columns: 1
        slots:
          "20":
            label: "Overworld"
            hover:
              - "<aqua>Forests, mountains, and oceans</aqua>"
```

Each entry accepts the optional `style`, `inventory.title` and `dialog.title`.
The dedicated ranking and profile dialogs use templates in their module files.
Set `dialog-row` in `modules/economy/baltop-menu.yml`, `modules/stats/menu.yml`
or `modules/leaderboards/menu.yml` to change their data lines. Style overrides
for the new category and ranking screens use `leaderboards` and
`leaderboard-ranks` respectively.
Both forms accept `slots.<number>.label` and `slots.<number>.hover`. Dialog slots
also accept `secondary-label` for an existing secondary action. Larger layouts
may use `dialog.rows-per-page` from 4 to 12 and `dialog.columns` from 1 to 2.

Minecraft 1.21.11 screenshots from the local Folia fixture

- [Settings categories](screenshots/0.4.5/settings-dialog.jpg)
- [Settings privacy tooltip](screenshots/0.4.5/privacy-hover.jpg)
- [Homes using custom item icons](screenshots/0.4.5/homes-dialog.jpg)
- [Home icon catalog before search](screenshots/0.4.5/home-icon-catalog.jpg)

Screen IDs

| Area | IDs |
| --- | --- |
| Travel | `rtp`, `warps`, `tpa-players`, `tpa-requests`, `homes-browser`, `homes-manage`, `homes-confirm`, `homes-icon-picker` |
| Kits | `kits`, `kits-editor` (inventory canvas), `kits-settings`, `kits-review` |
| Player | `help`, `welcome`, `stats`, `stats-loading`, `baltop`, `baltop-loading` |
| Preferences | `settings-main`, `settings-chat`, `settings-notifications`, `settings-privacy`, `settings-visuals`, `settings-world`, `settings-scoreboard` |
| Administration | `admin`, `admin-detail`, `admin-confirm`, `setup`, `setup-result`, `reload`, `punish`, `history` |
| Cases | `cases-title` and the `cases-` prefix followed by the title key minus `-title`, such as `cases-detail` |
| Regional | Regional home IDs match standalone home IDs. Travel uses `regional-rtp`, `regional-spawn` and regional warp screens `regional-warps-browser` and `regional-warps-confirm`. |

The native `homes-icon-picker` is a scrollable item catalog with an inline
search. Its columns accept 1–4; the grid's labels, hover text, widths and
default column count are configured in `modules/homes/menu.yml`.
See [Home icon configuration](HOMES.md#choose-a-home-icon).

## Existing servers: reviewed adoption

Back up the plugin directory and install the new JAR with the server stopped.
Then use `/edx setup` → Appearance → **Lime + Aqua menu preset**. This only adds
changes to a draft. Review every page before Apply. Closing discards the draft.
The ordinary validated, backed-up, grouped-save workflow still protects Apply.

The preset replaces bundled menu labels, icons, layout and palette. It preserves
feature/command enable switches, access rules, permission-role templates, world
names, RTP ranges, kit items/rewards/costs/cooldowns, balances and storage settings.
It does not recreate deleted world/kit definitions or owner-removed categories. It preserves custom chat
messages and announcement text, changing only their shared semantic colours and
the chat prefix. Owner-authored literal hex colours remain owner controlled.
Custom menu artwork/labels are replaced only after the explicit review/Apply.
Typography and sound preferences remain separate. No restart is needed for
visual settings; reopen an already-open menu after applying.

## Design contract

- Window titles: `<title>` (`#164E63`); tooltip headings: `<heading>`/`<sky>`
  (`#7DD3FC`). Aqua navigation: `<aqua>`/`<secondary>` (`#67E8F9`).
- Primary action: `<lime>`/`<action>` (`#B9F541`). Neutral readable body and muted
  metadata. `<red>` remains rose for destructive/enforcement actions;
  `<warning>`/`<orange>` remains amber for genuine caution.
- Meaning is written in labels, never communicated by colour alone.
- Previous/Next use arrows; Close is neutral. Leave/cancel must explain whether
  anything is saved. Destructive changes show their consequence before confirmation.
- Empty space is intentional. `fill-unused-slots: true` restores a filled
  backdrop where supported; `filler-enabled` is the leaderboard equivalent.
- Eight spaced travel cards per page. Counts beyond the first page are preserved.
  Homes retain paired beds/dyes and automatically expand/paginate with allowance.
- Kits default to **preview first**, then Claim, then the existing final review.
  `primary-action: CLAIM` restores the older shortcut; update `card-lore` too.
  Previews never replace item metadata or allow taking the displayed copies.
- No decorative repeating animation/task, extra entity scan or network texture
  lookup is introduced. Menu interactions retain owner, access and stale-view checks.

## Menu coverage

| Family | Included screens |
| --- | --- |
| Homes | Dashboard, empty slots, options, per-home icon picker, set/delete/rename review |
| Warps | Destinations, pages, empty state |
| RTP | Dimensions, unavailable state |
| Teleport requests | Player selector, incoming requests, direction and expiry hints |
| Kits | Collection, locked/empty cards, preview, claim/upgrade review, editor, settings, save review, overflow action |
| Economy | Sell selection/summary, sale/cancel controls, balance rankings/loading/empty |
| Help | Topics, read-only command cards, back/close, empty state |
| Stats | Private player profile, configured metrics, economy loading and unavailable states |
| Welcome | First-join welcome, rules action, start-playing action |
| Punishments | Categories, violation choices, review and enforcement confirmation |
| History | Records, warnings, archive audit, empty/page controls |
| Cases | List/filter, detail, evidence reader, audit, review, loading/empty |
| Administration | Modules, descriptions, reviewed switch, failure screen |
| Owner setup | Sections, world choices, appearance preset, draft review, role-template review |

Chat, announcements, countdowns, signs, MOTD/help fallbacks and console branding
use the refreshed defaults too. Existing placed signs retain their rendered text
until recreated. Vanilla crafting/anvil/etc. interfaces retain vanilla item layout
and costs; the plugin does not replace Minecraft's own screen artwork.

Automated contrast/content/click tests do not establish subjective perfection,
rendered-client appearance or audible quality. Keep those acceptance checks separate.
