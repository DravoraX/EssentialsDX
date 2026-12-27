# Interactive Signs

Configuration: `modules/signs/config.yml`. This optional module starts disabled.
It uses native standing, wall, and hanging sign blocks and native world persistence;
it does not scan chunks or maintain a database of every sign.

## Create a button

1. Enable the module and reload EssentialsDX.
2. Grant the creator both `essentialsdx.signs.create` and a type permission such
   as `essentialsdx.signs.create.kit`.
3. Place a sign and enter these **front-side** lines:

   ```text
   [edx]
   kit
   starter

   ```

The plugin formats and waxes the sign on the following region tick. `starter`
must be a real kit ID. For a warp, use `warp` and a warp ID. For `spawn`,
`workbench`, or `balance`, leave the third line empty. IDs use 1–24 letters,
digits, underscores, or hyphens. Kit command control words such as `claim`,
`edit`, and `save` are intentionally rejected as sign targets.

Right-click with the main hand to use a button. Both sides activate the same
action. A permissioned creator can replace a button by breaking and recreating
it. Ordinary text that looks like a button does nothing: an EssentialsDX PDC
marker in the block is required.

## Permissions

All these permissions default to operators only. A normal player needs explicit
LuckPerms/permission-plugin grants. Both columns are required for an operation:

| Operation | Base permission | Type permission (replace `<type>`) |
| --- | --- | --- |
| Create | `essentialsdx.signs.create` | `essentialsdx.signs.create.<type>` |
| Use | `essentialsdx.signs.use` | `essentialsdx.signs.use.<type>` |
| Break/change | `essentialsdx.signs.break` | `essentialsdx.signs.break.<type>` |

The five types are `kit`, `warp`, `spawn`, `workbench`, and `balance`.
Clicking additionally needs `essentialsdx.command.<type>` and the action's
ordinary permissions: kit-specific permission, warp restrictions, etc. Standard
prices, cooldowns, disabled-world checks, and module switches still apply.

Signs never run as console or operator and cannot contain arbitrary commands.
They resolve only EssentialsDX's own registered command, even if another plugin
owns the unqualified command label. Permissions are checked again on the
player's owning scheduler immediately before execution.

## Appearance, protection, and persistence

- Each type has four independently configurable MiniMessage lines. Brand colors
  and small caps follow the existing appearance system. Target IDs remain plain
  text. Existing signs retain their displayed text; recreate them after changing
  the design. Enable switches take effect on reload.
- Only allowed main-hand interactions activate a sign. Cancelled block use,
  sign editing, and breaking are respected; the module does not override claim
  plugins' denials. The use observer does not cancel the vanilla interaction.
- Signs are waxed to prevent accidental text-editor opening. Native dye/glow
  interactions are still vanilla-managed; protect them with your claim plugin
  if your server prohibits players changing sign colors.
- Direct breaking needs the break permissions. Optional explosion protection
  removes marked signs from the explosion's affected-block list. **Supporting
  blocks still need a land-claim/protection plugin**; this module is not a
  replacement for WorldGuard or a universal world-edit protection layer.
- Markers save with the world, not in YAML. Normal world-save/backup rules apply;
  an abrupt server crash before its next world save can lose a newly created
  sign. Copying a sign through a world editor requires that editor to preserve
  tile-entity PDC/NBT. Visible copied text alone is not sufficient.
- Disabling the module leaves ordinary waxed signs. No background sign scan,
  chunk loading, recurring timer, or player-object cache is created. One small
  per-player cooldown entry is removed at logout; all pending state clears on
  plugin shutdown.

This first module intentionally does not implement shop/trade/disposal signs,
arbitrary command signs, or cross-server signs. Use the dedicated economy, kits,
and network interfaces for those workflows instead of granting console access.

Native Folia 1.21.11 testing verified a formatted/waxed balance sign, explicit
LuckPerms deny/restore and persistence across a clean restart. See the exact
[release evidence and remaining test boundaries](MODULES_RELEASE.md).
