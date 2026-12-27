package com.dravorax.essentialsdx.listener;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.DurationParser;
import com.dravorax.essentialsdx.moderation.PunishmentRecord;
import com.dravorax.essentialsdx.moderation.PunishmentService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.Map;
import java.util.Optional;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

@SuppressWarnings("deprecation")
public final class ModerationListener implements Listener {
    private final PunishmentService punishments;
    private final ConfigurationManager configurations;
    private final PlatformScheduler scheduler;
    private final MessageService messages;

    public ModerationListener(final PunishmentService punishments, final ConfigurationManager configurations,
                              final PlatformScheduler scheduler, final MessageService messages) {
        this.punishments = punishments;
        this.configurations = configurations;
        this.scheduler = scheduler;
        this.messages = messages;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoin(final org.bukkit.event.player.PlayerJoinEvent event) {
        if (!enabled()) return;
        // Covers a durable ban committed between async pre-login and entity creation.
        punishments.activeBan(event.getPlayer().getUniqueId()).ifPresent(record ->
                event.getPlayer().kickPlayer(messages.legacy("<red>You are banned from this server.</red><newline>"
                        + "<gray><reason></gray><newline><gray>Appeal reference: <appeal></gray>",
                        Map.of("reason", record.reason(), "appeal", punishments.appealReference(record)))));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onLogin(final AsyncPlayerPreLoginEvent event) {
        if (!enabled()) return;
        final Optional<PunishmentRecord> ban = punishments.activeBan(event.getUniqueId());
        if (ban.isPresent()) {
            final PunishmentRecord record = ban.get();
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, messages.legacy(
                    "<red>You are banned from this server.</red><newline>"
                            + "<gray>Reason: <white><reason></white></gray><newline>"
                            + "<gray>Duration: <white><duration></white></gray><newline>"
                            + "<gray>Appeal reference: <appeal></gray>",
                    Map.of("reason", record.reason(),
                            "duration", DurationParser.describe(record.durationMillis()),
                            "appeal", punishments.appealReference(record))));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(final AsyncPlayerChatEvent event) {
        if (!enabled()) return;
        if (!configurations.file("modules/moderation/config.yml")
                .getBoolean("prevent-muted-chat", true)) {
            return;
        }
        final Optional<PunishmentRecord> mute = punishments.activeMute(event.getPlayer().getUniqueId());
        if (mute.isPresent()) {
            event.setCancelled(true);
            final Player player = event.getPlayer();
            scheduler.runEntity(player, () -> messages.send(player, "moderation.muted", Map.of(
                    "reason", mute.get().reason(),
                    "duration", DurationParser.describe(mute.get().durationMillis()))), () -> { });
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMove(final PlayerMoveEvent event) {
        if (!enabled()) return;
        if (event.getTo() == null || event.getFrom().getBlockX() == event.getTo().getBlockX()
                && event.getFrom().getBlockY() == event.getTo().getBlockY()
                && event.getFrom().getBlockZ() == event.getTo().getBlockZ()) return;
        if ((punishments.frozen(event.getPlayer().getUniqueId())
                && configurations.file("modules/moderation/config.yml")
                .getBoolean("prevent-frozen-movement", true))
                || punishments.jailed(event.getPlayer().getUniqueId())) {
            event.setTo(event.getFrom());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTeleport(final PlayerTeleportEvent event) {
        if (!enabled()) return;
        final String restriction = punishments.teleportRestriction(event.getPlayer().getUniqueId());
        if (restriction != null) {
            event.setCancelled(true);
            messages.send(event.getPlayer(), restriction);
        }
    }

    // Portal events have their own Bukkit handler list.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPortal(final PlayerPortalEvent event) {
        onTeleport(event);
    }

    private boolean enabled() {
        return configurations.file("modules/moderation/config.yml").getBoolean("enabled", true);
    }
}
