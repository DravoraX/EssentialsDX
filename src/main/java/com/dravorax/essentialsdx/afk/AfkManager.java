package com.dravorax.essentialsdx.afk;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.time.Instant;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;

/** Event-driven activity tracking with one bounded periodic timeout sweep. */
@SuppressWarnings("deprecation")
public final class AfkManager implements Listener, AutoCloseable {
    private final UserStateService users;
    private final ConfigurationManager configurations;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final Runnable cancelSweep;

    public AfkManager(final UserStateService users, final ConfigurationManager configurations,
                      final PlatformScheduler scheduler, final MessageService messages) {
        this.users = users;
        this.configurations = configurations;
        this.scheduler = scheduler;
        this.messages = messages;
        this.cancelSweep = scheduler.runGlobalAtFixedRate(this::sweep, 400L, 400L);
    }

    public boolean command(final CommandContext context) {
        final Player player = context.player().orElse(null);
        if (player == null) {
            return true;
        }
        final boolean next = !users.afk(player.getUniqueId());
        users.activity(player.getUniqueId(), Instant.now().toEpochMilli());
        users.setAfk(player.getUniqueId(), next);
        announce(player, next);
        return true;
    }

    @EventHandler
    public void onJoin(final PlayerJoinEvent event) {
        users.activity(event.getPlayer().getUniqueId(), Instant.now().toEpochMilli());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(final PlayerMoveEvent event) {
        if (configured("clear-on-move") && (event.getFrom().getBlockX() != event.getTo().getBlockX()
                || event.getFrom().getBlockY() != event.getTo().getBlockY()
                || event.getFrom().getBlockZ() != event.getTo().getBlockZ())) {
            activity(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(final AsyncPlayerChatEvent event) {
        if (configured("clear-on-chat")) {
            final Player player = event.getPlayer();
            // A chat event can outlive quit. The native entity scheduler retires
            // the old login before any activity can repopulate its cleared state.
            scheduler.runEntity(player, () -> {
                if (configured("clear-on-chat")) activity(player);
            }, () -> { });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(final PlayerCommandPreprocessEvent event) {
        final String root = event.getMessage().trim().split("\\s+", 2)[0].toLowerCase(java.util.Locale.ROOT);
        if (configured("clear-on-command") && !root.equals("/afk") && !root.equals("/essentialsdx:afk")) {
            activity(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventory(final InventoryClickEvent event) {
        if (configured("clear-on-inventory") && event.getWhoClicked() instanceof Player player) {
            activity(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInteract(final PlayerInteractEvent event) {
        if (configured("clear-on-interact")) {
            activity(event.getPlayer());
        }
    }

    private boolean configured(final String path) {
        return configurations.file("modules/afk/config.yml").getBoolean("enabled", true)
                && configurations.file("modules/afk/config.yml").getBoolean(path, true);
    }

    private void activity(final Player player) {
        if (users.activity(player.getUniqueId(), Instant.now().toEpochMilli())) {
            scheduler.runEntity(player, () -> announce(player, false), () -> { });
        }
    }

    private void sweep() {
        if (!configurations.file("modules/afk/config.yml").getBoolean("enabled", true)
                || !configurations.file("modules/afk/config.yml").getBoolean("automatic", true)) {
            return;
        }
        final long now = Instant.now().toEpochMilli();
        final long timeout = Math.max(30L, configurations.file("modules/afk/config.yml")
                .getLong("timeout-seconds", 300L)) * 1000L;
        for (final Player player : Bukkit.getOnlinePlayers()) {
            if (!users.afk(player.getUniqueId())
                    && now - users.lastActivity(player.getUniqueId(), now) >= timeout) {
                scheduler.runEntity(player, () -> {
                    if (configured("automatic")
                            && users.markAfkIfIdle(player.getUniqueId(), System.currentTimeMillis(), timeout)) {
                        announce(player, true);
                    }
                }, () -> { });
            }
        }
    }

    private void announce(final Player player, final boolean afk) {
        if (!configurations.file("modules/afk/config.yml").getBoolean("announce", true)) {
            messages.send(player, afk ? "afk.self-enter" : "afk.self-leave");
            return;
        }
        for (final Player viewer : Bukkit.getOnlinePlayers()) {
            final String playerName = player.getName();
            scheduler.runEntity(viewer, () -> {
                if (viewer.getUniqueId().equals(player.getUniqueId()) || viewer.canSee(player)
                        && (!users.vanished(player.getUniqueId()) || viewer.hasPermission("essentialsdx.vanish.see")))
                    messages.send(viewer, afk ? "afk.enter" : "afk.leave", Map.of("player", playerName));
            }, () -> { });
        }
    }

    @Override
    public void close() {
        cancelSweep.run();
    }
}
