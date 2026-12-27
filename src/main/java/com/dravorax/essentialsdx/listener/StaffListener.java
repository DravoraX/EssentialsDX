package com.dravorax.essentialsdx.listener;

import com.dravorax.essentialsdx.command.StaffCommands;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

@SuppressWarnings("deprecation")
public final class StaffListener implements Listener {
    private static final java.util.Set<String> SENSITIVE_LABELS = java.util.Set.of(
            "login", "l", "register", "reg", "changepassword", "changepass", "password", "passwd",
            "2fa", "totp", "authme", "loginsecurity", "report", "cases", "reports", "msg", "tell", "whisper",
            "pm", "w", "reply", "r", "staffchat", "sc", "clearhistory", "punish", "mute", "tempmute", "unmute", "ban", "tempban", "unban", "banip", "unbanip", "freeze", "unfreeze", "jail", "unjail", "sudo");
    private final UserStateService users;
    private final StaffCommands commands;
    private final ConfigurationManager configurations;
    private final PlatformScheduler scheduler;
    private final MessageService messages;

    public StaffListener(final UserStateService users, final StaffCommands commands,
                         final ConfigurationManager configurations, final PlatformScheduler scheduler,
                         final MessageService messages) {
        this.users = users;
        this.commands = commands;
        this.configurations = configurations;
        this.scheduler = scheduler;
        this.messages = messages;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(final AsyncPlayerChatEvent event) {
        final Player player = event.getPlayer();
        final UUID playerId = player.getUniqueId();
        if (users.staffChat(playerId)) {
            event.setCancelled(true);
            final Object authority = commands.authority(playerId);
            if (authority == null) return;
            final String content = event.getMessage();
            scheduler.runEntity(player, () -> {
                if (!commands.authorityCurrent(playerId, authority) || !users.staffChat(playerId)) return;
                if (!configurations.file("modules/staff/config.yml").getBoolean("enabled", true)
                        || !configurations.file("modules/staff/config.yml").getBoolean("commands.staffchat", true)
                        || !player.hasPermission("essentialsdx.command.staffchat")) {
                    users.staffChat(playerId, false);
                    messages.send(player, "error.no-permission");
                    return;
                }
                commands.broadcastStaff(player, content, authority);
            }, () -> { });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(final PlayerCommandPreprocessEvent event) {
        if (!configurations.file("modules/staff/config.yml").getBoolean("enabled", true)) {
            return;
        }
        final Player player = event.getPlayer();
        final UUID playerId = player.getUniqueId();
        final Object playerAuthority = commands.authority(playerId);
        if (playerAuthority == null) return;
        final String command = auditedCommand(event.getMessage());
        final String playerName = player.getName();
        final long revision = configurations.revision();
        for (final UUID id : users.commandSpies()) {
            if (id.equals(playerId)) {
                continue;
            }
            final Player spy = Bukkit.getPlayer(id);
            final Object spyAuthority = commands.authority(id);
            if (spy != null && spyAuthority != null) {
                scheduler.runEntity(spy, () -> {
                    if (configurations.revision() == revision && commands.authorityCurrent(id, spyAuthority)
                            && commands.authorityCurrent(playerId, playerAuthority)
                            && users.commandSpy(id) && spy.hasPermission("essentialsdx.command.commandspy")
                            && configurations.file("modules/staff/config.yml").getBoolean("enabled", true)
                            && configurations.file("modules/staff/config.yml").getBoolean("commands.commandspy", true)) {
                        messages.sendRaw(spy, configurations.file("modules/staff/config.yml")
                                        .getString("commandspy-format", "<lime>[Command Spy]</lime> <player>: /<command>"),
                                Map.of("player", playerName, "command", command));
                    }
                }, () -> { });
            }
        }
        if (configurations.file("modules/antiabuse/config.yml").getBoolean("staff-abuse-log", true)
                && player.hasPermission("essentialsdx.admin.*")) {
            Bukkit.getLogger().info("[EssentialsDX StaffAudit] " + playerName + ": /" + command);
        }
    }

    /**
     * Authentication, private messages and punishment evidence stay out of this plugin's
     * spy messages or staff audit log. This does not control vanilla, proxy, or other
     * plugins' command logging; private evidence input must not rely on command text.
     */
    static String auditedCommand(final String raw) {
        final String command = raw.replaceFirst("^/", "");
        final String[] parts = command.trim().split("\\s+");
        for (final String part : parts) {
            final String normalized = part.toLowerCase(java.util.Locale.ROOT).replaceFirst("^/+", "");
            final String bare = normalized.substring(normalized.lastIndexOf(':') + 1);
            if (SENSITIVE_LABELS.contains(bare) || normalized.startsWith("--password")
                    || normalized.startsWith("--token") || normalized.startsWith("--secret")
                    || normalized.startsWith("--evidence")) {
                return parts[0] + " [arguments redacted]";
            }
        }
        return command.replace('\r', ' ').replace('\n', ' ');
    }
}
