# Automatic incoming teleport requests

`/tpaauto` is an explicit, session-only convenience. It is OFF when you join.
It never automatically accepts `/tpahere`, which would move you to another player.

| Command | Effect |
|---|---|
| `/tpaauto` | Toggle consent for this login |
| `/tpaauto on` | Accept incoming `/tpa` requests automatically |
| `/tpaauto off` | Require manual acceptance again |
| `/tpaauto status` | Show current session consent without changing it |

Disconnecting or restarting clears consent. Enabling does not accept old pending
requests retroactively. Disabling does not undo a request already accepted; an
already-started teleport still follows the normal cancellation rules.

## Owner configuration

Both `essentialsdx.command.tpaauto` and `essentialsdx.command.tpa` are required.
They default to operators, not all players. Grant them deliberately through your
permission manager. `/edx permissions check <player> tpaauto` explains both grants.

In `modules/teleport/config.yml`, set `commands.tpaauto: false` to disable the command
and automatic acceptance. The teleport module and `commands.tpaccept` must also be
enabled. Turning a command off does not erase a player's session preference; it
prevents its use, and the next disconnect resets the preference.

The normal spam limits, visibility checks, safety checks and configurable teleport
countdown still apply. Permission/configuration/consent checks run again on the
recipient's entity thread before accepting the captured request. A later request
with the same sender name cannot replace that reviewed request identity.

Messages are in `messages.yml` under `tpa.auto-enabled` and `tpa.auto-disabled`.
The read-only help entry is in `modules/player/help-menu.yml` under
`categories.travel.entries.automatic-requests` (use your existing category layout
if you have customized it). New defaults do not justify overwriting custom menus;
copy the bundled entry into your chosen help category if it is absent after upgrade.

This addition is newer than the September 24 recovery JAR. Consult the exact build's
verification report before assuming it is included in an older artifact.
