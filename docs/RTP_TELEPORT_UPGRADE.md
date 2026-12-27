# RTP, teleport countdowns and module-menu upgrade

This development increment fixes the reproduced Folia RTP failure without disabling
collision, hazard, permission or region-ownership checks. For exact test scope and
remaining release gates, see [September 21 verification](DEVELOPMENT_VERIFICATION_2026-09-21.md).

## Install without losing your settings

Stop the server normally, back up `plugins/EssentialsDX`, replace the old plugin JAR
with this build, and start normally. Keep only one EssentialsDX JAR in `plugins`.
Do not use Bukkit `/reload`. Existing YAML values are preserved; new missing keys
inherit bundled defaults. Old `delay-seconds: 3` does **not** become 5 automatically.
Copy only the settings you want to change, not an entire example over your file.

After editing YAML, use `/edx reload preview`, review the file/key changes, then
`/edx reload confirm`. Invalid candidates keep the last working configuration.
Restart-only settings are reported and remain pending until a full restart.

## Five-second screen countdown

In `modules/teleport/config.yml`, set:

```yaml
delay-seconds: 5
allow-delay-bypass: true
countdown:
  display: TITLE
  sound: true
```

Keep the other existing keys. `TITLE` puts the timer on the player's screen.
Alternatives are `ACTION_BAR`, `CHAT`, and `NONE`. The `NONE` choice hides text;
set `sound: false` as well for silence. Title/subtitle/action-bar/chat templates
are separately configurable in this same file, with `<seconds>` and `<reason>`.
The default title uses small caps and the orange/lime palette. Player names and
numbers are not converted into decorative characters.

`essentialsdx.teleport.delay.bypass` skips the warm-up when `allow-delay-bypass`
is true. Operators have that bypass by default. To test the normal player timer
as OP, temporarily set `allow-delay-bypass: false` and review/reload it.

Each of `homes`, `warps`, `rtp`, `spawn`, `hub` and `utility` has these keys in its
own `modules/<feature>/config.yml`:

```yaml
teleport:
  delay-seconds: -1
  countdown-display: INHERIT
```

`-1` inherits the shared delay; `0` makes just that feature immediate; `1..300`
sets its own delay. `INHERIT` uses the shared display, or choose any of the four
modes above. For example, RTP can use a five-second title while homes use a
three-second action bar. In the teleport file, `tpa.teleport` covers accepted
TPA/TPA-here requests and `back.teleport` covers `/back`. Utility covers `/top`
and `/jump`. Lifecycle placement such as first-join/respawn remains immediate.
Proxy/network transfers are not an assertion of a cross-server countdown protocol.

The `/countdown` command is a separate announcement feature. It is not the travel
warm-up, and `/countdown cancel` does not cancel someone else's teleport.

## RTP worlds, limits and troubleshooting

Destination cards and named `/rtp <profile>` commands use
`modules/rtp/worlds.yml`. Each profile controls its real world folder name,
permission, icon, enabled state, radius and allowed landing-height range. Keep
the Overworld, Nether and End names matched to your server's actual loaded worlds.
The menu layout is in `modules/rtp/menu.yml`. These files include examples.

Global defaults in `modules/rtp/config.yml` now include:

```yaml
search:
  maximum-concurrent: 8
  timeout-seconds: 30
  log-diagnostics: false
```

The concurrency cap is shared across players and worlds, not eight per player.
Extra requests receive a busy response; there is no unlimited queue. A cancelled
or timed-out native chunk load keeps its admission slot until it actually finishes.
Search timeout is wall-clock time and excludes the later travel countdown.
Failed searches do not charge the success cooldown.

Folia's asynchronous chunk-generation completion did not guarantee readable terrain
on subsequent region callbacks. The fix retains reference-counted plugin chunk
tickets until validation/teleport completes, then releases them. Checks still run
only on owned chunks. Fractional surfaces such as slabs are checked at their actual
collision height; unsafe support, liquids, blocked headroom and borders are rejected.

If RTP still fails on your world:

1. Enable `search.log-diagnostics` temporarily and review/reload.
2. Confirm the requested profile points at a loaded world and a usable Y range.
3. Check that the world border leaves enough room for the minimum radius.
4. Reproduce once and inspect the summary: candidate columns, unreadable columns,
   tested surfaces, unsafe surfaces and handoffs. It contains no player coordinates.
5. `/edx debug` shows retained teleport chunks; after operations settle this should
   return to zero. Disable diagnostics again after collecting evidence.

There is deliberately no promise that every arbitrary profile contains safe ground.
Void worlds, tiny borders and forbidden height ranges can legitimately fail. On
Spigot, the fallback chunk API is synchronous on its main thread; only Paper/Folia
use the asynchronous chunk API. Profile before raising generation concurrency.

## Why the admin menu refused your change

Your screenshot showed **unapplied file edits**, not a permission bypass or a failed
module loader. The editor refuses to silently apply unrelated disk edits when you
click one module. It now opens an explicit error screen with a back button and
identifies the affected files in chat. No new module state is published on failure.

Run `/edx reload preview`, review and confirm legitimate changes, then reopen
`/edx admin`. Fix invalid YAML first if validation reports an error. The toggle has
a final review, a per-player duplicate-save guard, and a last-moment permission
check. Successful saves reopen the module list with its new status. The default
layout explicitly includes all 25 module cards.

## Pterodactyl restart

Folia uses `restart.mode: EXTERNAL`. Do **not** acknowledge external restart until
your host confirms automatic relaunch after a clean in-game stop. The plugin can
shut down gracefully but cannot restart its own exited JVM. Follow the
[Pterodactyl-specific restart guide](RESTART.md#pterodactyl--folia); no panel API key
is needed for this supervised mode. The local test supervisor is not a production
Pterodactyl installation.
