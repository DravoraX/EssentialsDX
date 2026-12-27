# Homes dashboard

`/home` and `/homes` open the dashboard, including for players with no saved homes. In the chest layout, left-click a saved home to travel. The dye below an empty slot reviews saving your current position. The dye below a saved home reviews deletion. Right-click a saved home or its dye for options. In dialog mode, select the saved home's item button to travel. Its separate **Edit** button opens **Rename**, **Change Icon** and **Remove**. **Rename** opens a text field in dialog mode. Chest mode uses a private command suggestion. Both styles review the new name before saving.

The default is five available slots on new installations. Set `homes.default-limit` in `config.yml`, or grant `essentialsdx.homes.limit.6` / `.7` to a LuckPerms group. The row expands up to seven columns, then paginates. Lowering an allowance never hides or deletes existing homes. Existing installations keep their explicit limit; an update does not silently raise it.

Configure the layout, materials, optional Mojang head textures, titles, lore and confirmation text in `modules/homes/menu.yml`. Default size 36 follows the reference's four-row structure. `home-slots: []` centers automatically; an explicit list fixes the home slots, with each management dye exactly nine slots below. Do not put a bed/dye in a header or footer control slot. The legacy `home-material` setting migrates to `entry-material` unless you already supplied the new key.

## Choose a home icon

Open a saved home's options and choose **Change Icon**. In dialog mode, the
search field and the scrollable item grid are on the same screen. Type `G`
and select **Find Items** to show every item starting with G. **Show All**
clears the filter, and **Default Icon** restores the server's default.
Select any item to save it as the icon. You can also use a name like
`cherry sapling` or `minecraft:cherry_sapling`.

The chest picker uses **Previous** and **Next** for browsing and offers a private
command suggestion for search. Grant `essentialsdx.homes.icon` alongside
dashboard access. Players can choose an item without owning a copy.

In `modules/homes/menu.yml`, `home-icons.choices` lists up to 28 shortcut
materials. Set `allow-any-item: false` to restrict selection and display to
that list.

```yaml
home-icons:
  enabled: true
  allow-any-item: true
  choices: [CYAN_BED, COMPASS, AMETHYST_SHARD, EMERALD]
  dialog-grid:
    columns: 4
    button-width: 92
    input-width: 250
```

The dialog grid adjusts with Minecraft's GUI scale. Owners can choose fewer
columns or narrower buttons for smaller displays and customize the field,
controls and tooltips under `home-icons.dialog-grid`. Use
`gui.menus.homes-icon-picker.style: INVENTORY` in `config.yml` to use the chest
picker with the rest of the Homes dialogs. The old `dialog-page-size` setting
is superseded by scrolling.

A custom icon belongs to one home and survives a restart or rename. Disabling
the picker or applying a restriction that excludes the saved item restores
`entry-material` or `entry-texture` for display. The stored selection stays in
place. Keep the same icon settings across shared-home workers.

## Direct commands

- `/home <name>` — travel.
- `/home edit <name>` — open the home’s options.
- `/home icon <name> [item]` — open the icon picker with an optional item search.
- `/home set <name>` or `/sethome <name>` — save/update immediately.
- `/home delete <name>`, `/home remove <name>` or `/delhome <name>` — delete immediately.
- `/home rename <old> <new>` or `/renamehome <old> <new>` — review a rename.

The dashboard requires `essentialsdx.command.home`. Setting, deletion and renaming additionally require `essentialsdx.command.sethome`, `.delhome` and `.renamehome` respectively. The base home permission never grants these mutations. Module and command switches remain enforced. GUI mutations are rechecked on confirmation; stale saved locations or duplicate rename destinations are refused.

Confirmations apply to menu changes and renames. Existing direct set/delete commands deliberately retain their immediate behavior. The dashboard does not bypass teleport safety, delays, world restrictions or home limits.

If terrain now obstructs a saved home, `safe-recovery` in `modules/homes/config.yml` can find nearby safe ground without overwriting that home. Collision checks include fractional surfaces and the full standing footprint. See [teleport safety and recovery](TELEPORT_SAFETY.md) for limits, exact-only configuration and outstanding native-server checks.
