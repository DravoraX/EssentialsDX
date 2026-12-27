# Owner setup, reload, maintenance and warp menus

## Enable a module and actually save it

1. Open `/edx setup`, then **Modules**.
2. Click a module. **Active now** shows the live switch; **Selected** is your draft.
3. Click the green **Review & Save** block at the bottom of that same page.
4. Check the changes, then click **Apply Reviewed Changes**. Wait for **Setup Saved**.

Closing the draft does not save it. Module activation does not grant permissions
or turn on individually disabled commands. The new command-denial message tells
you when the module is enabled but its command is disabled, and names the YAML
file/key. For example, `/craft` is an alias of `workbench` and uses
`modules/workstations/config.yml -> commands.workbench` plus
`essentialsdx.command.workbench`. It also respects `stations.workbench.enabled`
and disabled worlds. `/edx permissions check YourName craft` explains the base gate.

Discord additionally needs a valid private webhook before it can be enabled;
setup explains a missing webhook rather than adding an unsavable selection.
Network/hub features still need the configured proxy/destination. Economy-provider
and other startup-only settings explicitly require a full restart.

## Reload: green Apply, red Cancel

Players run **`/edx reload`**. A menu opens after every managed file is validated.
Cards show changed **file/key paths**, never values or credentials. Orange cards
wait for a full restart. Click the **green block** to back up/apply the reviewed
configuration, or the **red block** to keep the current runtime settings.
No typed confirmation is required in game; Escape cancels too.

Invalid YAML/settings open a readable error menu naming the file/problem; the
previous working configuration stays active. Fix the file, then click **Check
Again** and review the new snapshot. Edits made after opening, changed permissions,
an expired review or another applied configuration require a fresh review.
Concurrent owners may preview independently; they cannot apply each other's GUI.

Console cannot display inventory menus and retains `/edx reload preview`, then
`/edx reload confirm`. Legacy player forms of those commands open the GUI instead
of bypassing the review. Reload means **managed configuration**, not re-reading
live player/location/economy data or reloading the plugin JAR. Do not use Bukkit's
generic `/reload` to update this plugin, particularly on Folia.

## Maintenance using in-game names

```text
/maintenance allow YourName
/maintenance allow Alex
/maintenance list
/maintenance on Updating the server
/maintenance remove Alex
/maintenance off
```

Names work before a player's first join, ignore letter case, and are saved and
audited before success is confirmed. OP alone does not bypass maintenance; allow
your own name before turning it on in game. Console can always turn it off.
Existing online players are not automatically kicked. IP bans remain enforced
even for maintenance-allowed names.

Alternatively, edit `modules/maintenance/config.yml`:

```yaml
allowed-names: [YourName, Alex]
```

Then use the reload GUI. `/maintenance remove` changes command-saved entries,
not this separate file list. Remove file-based names from YAML. UUIDs remain
optional for stable account access, not mandatory setup input.

Name-based access follows the IGN: remove old names after a rename because a
different account could later acquire that name. Offline/proxy servers must be
secured; a name allowlist is not authentication.

## Warp destinations and appearance

Stand at the destination and run `/setwarp shop`. `/warp` and `/warps` open the
menu, including a useful empty state before the first warp exists. New/deleted
warps update already-open menus **after the durable save succeeds**, not before.
The refresh button and page navigation also resolve the live library. No repeating
player/entity scan or synchronous location-file reload is added.
Since 0.3.3, a successful bulk migration also refreshes open menus once after the
entire commit. Preview, failed saves, duplicate-only and home-only imports do not
pretend that warps changed. Successful internal location loads notify if the
destinations or their ordering changed; `/edx reload` still does not reload live
player/location data files.

`modules/warps/menu.yml` controls the title, item materials, text/lore, spacing,
small-menu centering, filler, navigation and per-destination cards. Example:

```yaml
show-unlisted: true
hide-locked: true
center-small-menus: true
destinations:
  shop:
    enabled: true
    material: EMERALD
    name: '<lime><bold>Sᴇʀᴠᴇʀ Sʜᴏᴘ</bold></lime>'
    lore:
      - '<body>Buy supplies and sell your loot.</body>'
      - ''
      - '<aqua>Click to visit →</aqua>'
    permission: 'essentialsdx.warps.shop'
    order: 10
```

Use the saved **lowercase warp ID**, not its displayed title. The YAML card does
not create coordinates; `/setwarp shop` creates those. `show-unlisted: true` means
new warps appear without another YAML edit. Lower `order` appears first; ties keep
the library's order. With `hide-locked: false`, locked cards explain the restriction.
Permission/enabled restrictions apply to typed `/warp shop` too, including a final
warm-up check; deleting/moving the reviewed warp can cancel pending travel.
Since 0.3.3, regular `/warp` tab suggestions include only listed, enabled and
currently permitted destinations. Permission changes and configuration reloads
affect the next completion. `hide-locked: false` can display grey locked GUI cards,
but it does not advertise inaccessible destinations in completion. Authorized
staff `/delwarp` suggestions still include every saved name so disabled/hidden
destinations remain manageable. `show-unlisted: false` curates discovery, not
typed travel authority: a permitted player who already knows an unlisted ID may
still use it. Names are not authentication secrets.

After editing, `/edx reload` → green Apply refreshes existing warp menus. Use
`/setwarp` and `/delwarp` for live location changes; never edit `data/locations.yml`
while the plugin is running. Back up before offline data migration.

Fresh installations receive the new lime/aqua defaults. Existing custom text is
preserved. To adopt bundled artwork, review `/edx setup` → **Appearance** →
**Lime + Aqua menu preset** → Apply, or merge only the desired warp-menu settings.
Back up customized YAML first. The UI uses labeled actions, generous spacing and
semantic colors; color alone is not the confirmation instruction.
