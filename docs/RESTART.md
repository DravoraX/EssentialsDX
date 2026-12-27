# Restart setup and title countdown

`/restart` opens a confirmation window. The **same sender** must then run `/restart confirm` within 15 seconds by default. `/restart cancel` cancels preparation or the countdown, but cannot undo a handoff that has already begun. All three require `essentialsdx.command.restart`; grant this only to server administrators. Console uses the same confirmation flow. `/essentialsdx:restart` is the explicit EssentialsDX command when diagnosing command conflicts.

The plugin first checks the relaunch setup. It then displays a small-caps title and a seconds subtitle to online players each second, with optional quiet ticks in the last five seconds. At zero it displays the final title for one extra second before requesting restart/shutdown. Settings are in `modules/utility/config.yml`, under `restart`. Unit tests do not stop a server. The separate [September 21 acceptance run](DEVELOPMENT_VERIFICATION_2026-09-21.md) did verify EXTERNAL shutdown/relaunch on an authorized disposable Folia fixture with a bounded supervisor; it did not restart the operating system or use a live hosting panel.

## Choose the correct mode

### Paper, Spigot or Purpur with a restart script

Keep `restart.mode: NATIVE`. In the **server's** active `spigot.yml`, configure `settings.restart-script` to your actual working startup script. It must exist and be readable from the server process working directory. EssentialsDX reads the active server configuration, so custom server config paths are respected. The script check runs off-thread and does not execute the script. A path containing spaces may not work with the native first-token parser; follow your server's script conventions. A readable file alone does not prove that Java, permissions, arguments, paths or port handling inside it are correct.

Paper documents both the [restart command](https://docs.papermc.io/paper/reference/commands/) and [restart-script setting](https://docs.papermc.io/paper/reference/spigot-configuration/). Its native [restart implementation](https://github.com/PaperMC/Paper/blob/main/paper-server/src/main/java/org/spigotmc/RestartCommand.java) can stop the server even when the script is missing. The new preflight prevents that known missing-file case before the countdown; it cannot guarantee successful execution of an arbitrary startup script.

### Folia or externally supervised hosting

Configure your panel, process supervisor or start wrapper to **relaunch after a graceful server shutdown** first. Then use:

```yaml
restart:
  mode: EXTERNAL
  external-restart-confirmed: true
```

Folia is restricted to this mode: EssentialsDX avoids the legacy Spigot native restart path on region threads. Folia's [region-threading patch](https://github.com/PaperMC/Folia/blob/ver/1.21.11/folia-server/paper-patches/features/0001-Region-Threading-Base.patch) also removes the built-in Spigot restart-command registration. External mode requests `Server.shutdown()` on the global scheduler; player titles/sounds run on each player's entity scheduler.

**A panel's Restart button does not necessarily mean it restarts after `/stop`.** Verify this behavior with your host before setting the acknowledgement to true. Otherwise EXTERNAL merely stops the server. EssentialsDX does not call a hosting-panel API, install a supervisor, start shell processes, force-kill Java, or bypass normal save/disable hooks. No plugin can relaunch itself once its JVM has exited.

### Pterodactyl + Folia

Use the EXTERNAL configuration above only after your host confirms that Wings restarts
this server after a clean in-game shutdown. Ask the provider to verify server crash
detection and `system.crash_detection.detect_clean_exit_as_crash` in the node's Wings
configuration. Do not put that Wings setting in EssentialsDX's YAML. Managed-panel users
usually cannot edit node settings themselves.

Wings distinguishes a clean exit from a panel-requested stop and also applies a repeat-crash
cooldown. Its upstream default currently detects clean exits, but hosts can override it.
This is why merely knowing the panel brand cannot safely enable shutdown automatically.
The [Wings configuration](https://github.com/pterodactyl/wings/blob/develop/config/config.go)
and [crash handler](https://github.com/pterodactyl/wings/blob/develop/server/crash.go) define
these controls. Confirm behavior on a disposable instance or a planned maintenance window.

Once verified: edit `plugins/EssentialsDX/modules/utility/config.yml`, set
`restart.mode: EXTERNAL` and `restart.external-restart-confirmed: true`, then run
`/edx reload preview` and `/edx reload confirm`. `/restart`, followed by `/restart confirm`,
will show the configured title countdown and request a graceful shutdown; Wings owns
the relaunch. On a Regional worker, run the preview, then restart the worker to apply the YAML edits. Keep the panel available to start the server manually if supervision fails.
No API key is needed for this mode; do not paste panel credentials into chat.

## Appearance and timing

`restart.title` controls the title, subtitle, final lines and display timing. Templates support MiniMessage/theme tags and `<seconds>`. Default small-caps authored headings, a contrasting numeric timer and no repeated fade-in follow the UI/UX skill's hierarchy, readability and restrained-motion guidance. Native Minecraft client rendering still needs visual acceptance. Sound respects `appearance.yml`; disable `restart.sound.enabled` for silence. `restart.chat-enabled` optionally adds chat milestones; console always receives milestones.

Each update is formatted once, not once per player. Stale queued updates are ignored. New arrivals appear in the next online-player snapshot; disconnected entities retire their callbacks. Cancelled titles expire shortly afterward without resetting unrelated titles from other plugins. Minecraft ticks drive the countdown: lag or an empty paused server may delay it. The administrator must still be connected and have restart permission when the countdown ends. Disabling the utility module or restart command cancels the countdown. Changing the restart mode or withdrawing the external supervisor acknowledgement prevents the pending restart at dispatch. Display changes apply to the next countdown.

## Troubleshooting

- **Only a confirmation message:** run `/restart confirm` within the shown window. No shutdown occurs on the first command.
- **No permission:** explicitly grant the restart node to the intended administrator.
- **Missing script:** repair the active server's `settings.restart-script`, or configure an external supervisor and select EXTERNAL.
- **Server stops but never returns:** the host/start script is not relaunching it. Check host logs and startup-script output; changing title settings cannot solve this.
- **Wrong plugin responds:** try `/essentialsdx:restart`, and check command aliases/other command-blocking plugins. Deliberately namespaced native commands remain outside EssentialsDX's countdown.
- **Restart failed:** inspect the console reason. Detected setup/scheduling/API failures release the pending state so a repaired configuration can be retried.

Acceptance still needed on the actual host: full stop/save/relaunch, reconnect, title rendering, separate Folia regions, server pause, cancellation at the final second and clean shutdown under load. Unit tests verify control flow and API calls, not host behavior or a completed process relaunch.
