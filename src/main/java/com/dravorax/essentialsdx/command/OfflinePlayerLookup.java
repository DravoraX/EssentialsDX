package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/** Name resolution may contact Mojang or read player data; never run it on a region/tick thread. */
final class OfflinePlayerLookup {
    private static final UUID CONSOLE = new UUID(0L, 0L);
    private final PlatformScheduler scheduler;
    private final ConfigurationManager configurations;
    private final MessageService messages;
    private final Set<UUID> pendingSenders = ConcurrentHashMap.newKeySet();
    private final Semaphore capacity = new Semaphore(32);

    OfflinePlayerLookup(final PlatformScheduler scheduler, final ConfigurationManager configurations,
                        final MessageService messages) {
        this.scheduler = scheduler;
        this.configurations = configurations;
        this.messages = messages;
    }

    void resolve(final CommandContext context, final String name, final String module, final String command,
                 final String permission, final boolean requireKnown, final Consumer<OfflinePlayer> action) {
        if (!validName(name)) {
            messages.send(context.sender(), "error.player-not-found", Map.of("player", name == null ? "" : name));
            return;
        }
        final Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            if (allowed(context, module, command, permission)) action.accept(online);
            return;
        }
        final UUID senderId = context.sender() instanceof Player player ? player.getUniqueId() : CONSOLE;
        if (!pendingSenders.add(senderId)) {
            messages.send(context.sender(), "antiabuse.slow-down");
            return;
        }
        if (!capacity.tryAcquire()) {
            pendingSenders.remove(senderId);
            messages.send(context.sender(), "antiabuse.slow-down");
            return;
        }
        final AtomicBoolean released = new AtomicBoolean();
        final Runnable release = () -> {
            if (released.compareAndSet(false, true)) {
                capacity.release();
                pendingSenders.remove(senderId);
            }
        };
        scheduler.runAsync(() -> {
            try {
                @SuppressWarnings("deprecation") final OfflinePlayer resolved = Bukkit.getOfflinePlayer(name);
                final boolean known = !requireKnown || resolved.hasPlayedBefore() || resolved.isOnline();
                respond(context, () -> {
                    if (!allowed(context, module, command, permission)) return;
                    if (!known) messages.send(context.sender(), "error.player-never-seen", Map.of("player", name));
                    else action.accept(resolved);
                });
            } catch (final RuntimeException failure) {
                Bukkit.getLogger().warning("[EssentialsDX] Offline player lookup failed ("
                        + failure.getClass().getSimpleName() + ") for " + name);
                respond(context, () -> messages.send(context.sender(), "error.player-not-found", Map.of("player", name)));
            } finally {
                release.run();
            }
        }, release);
    }

    private boolean allowed(final CommandContext context, final String module, final String command,
                            final String permission) {
        if (context.sender() instanceof Player player && !player.isOnline()) return false;
        if (!context.sender().hasPermission(permission)
                || !configurations.file("modules/" + module + "/config.yml").getBoolean("enabled", true)
                || !configurations.file("modules/" + module + "/config.yml").getBoolean("commands." + command, true)) {
            messages.send(context.sender(), "error.no-permission");
            return false;
        }
        return true;
    }

    private void respond(final CommandContext context, final Runnable action) {
        if (context.sender() instanceof Player player) scheduler.runEntity(player, action, () -> { });
        else scheduler.runGlobal(action);
    }

    static boolean validName(final String name) {
        return name != null && name.matches("[A-Za-z0-9_]{1,16}");
    }
}
