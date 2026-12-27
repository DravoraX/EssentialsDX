package com.dravorax.essentialsdx.listener;

import com.dravorax.essentialsdx.command.NicknameCommands;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.menu.WelcomeMenuController;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.storage.LocationRepository;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import com.dravorax.essentialsdx.user.PlayerProfileRepository;
import com.dravorax.essentialsdx.user.UserStateService;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public final class PlayerLifecycleListener implements Listener {
    private final PlayerProfileRepository profiles;
    private final UserStateService users;
    private final NicknameCommands nicknames;
    private final ConfigurationManager configurations;
    private final MessageService messages;
    private final WelcomeMenuController welcomeMenu;
    private final PlatformScheduler scheduler;
    private final LocationRepository locations;
    private final TeleportCoordinator teleports;

    public PlayerLifecycleListener(final PlayerProfileRepository profiles, final UserStateService users,
                                   final NicknameCommands nicknames, final ConfigurationManager configurations,
                                   final MessageService messages, final WelcomeMenuController welcomeMenu,
                                   final PlatformScheduler scheduler, final LocationRepository locations,
                                   final TeleportCoordinator teleports) {
        this.profiles = profiles;
        this.users = users;
        this.nicknames = nicknames;
        this.configurations = configurations;
        this.messages = messages;
        this.welcomeMenu = welcomeMenu;
        this.scheduler = scheduler;
        this.locations = locations;
        this.teleports = teleports;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(final PlayerJoinEvent event) {
        final boolean firstJoin = !event.getPlayer().hasPlayedBefore();
        profiles.joinDurably(event.getPlayer().getUniqueId(), event.getPlayer().getName(), Instant.now().toEpochMilli())
                .exceptionally(failure -> { org.bukkit.Bukkit.getLogger().warning("[EssentialsDX] Join profile was not committed; inspect profile storage before declaring recovery complete."); return null; });
        nicknames.applySaved(event.getPlayer());
        routeJoinSpawn(event.getPlayer(), firstJoin);
        if (!configurations.file("modules/joinquit/config.yml").getBoolean("enabled", true)
                || hiddenPresence(event.getPlayer())
                || event.getPlayer().hasPermission(configurations.file("modules/joinquit/config.yml")
                .getString("silent-permission", "essentialsdx.joinquit.silent"))) {
            event.setJoinMessage(null);
            return;
        }
        final String path = firstJoin ? "first-join-message" : "join-message";
        event.setJoinMessage(messages.legacy(configurations.file("modules/joinquit/config.yml")
                .getString(path, "<green>+ <player></green>"), Map.of("player", event.getPlayer().getName())));
        final String sound = configurations.file("modules/joinquit/config.yml").getString("join-sound", "");
        if (sound != null && !sound.isBlank()) {
            messages.playSound(event.getPlayer(), sound,
                    (float) configurations.file("modules/joinquit/config.yml").getDouble("join-sound-volume", 0.55),
                    (float) configurations.file("modules/joinquit/config.yml").getDouble("join-sound-pitch", 1.2));
        }
        if (firstJoin) {
            if (configurations.file("modules/joinquit/config.yml").getBoolean("tutorial.enabled", true)) {
                configurations.file("modules/joinquit/config.yml").getStringList("tutorial.lines")
                        .forEach(line -> messages.sendRaw(event.getPlayer(), line));
            }
            if (configurations.file("modules/joinquit/config.yml").getBoolean("join-effect.enabled", true)) {
                try {
                    final org.bukkit.Particle particle = org.bukkit.Particle.valueOf(configurations
                            .file("modules/joinquit/config.yml")
                            .getString("join-effect.particle", "HAPPY_VILLAGER"));
                    event.getPlayer().spawnParticle(particle, event.getPlayer().getLocation(), Math.max(1,
                            configurations.file("modules/joinquit/config.yml")
                                    .getInt("join-effect.count", 18)));
                } catch (final IllegalArgumentException ignored) {
                    // Configuration validation can flag invalid enum names; joining must remain safe.
                }
            }
            if (configurations.file("modules/joinquit/config.yml").getBoolean("welcome-gui", true)) {
                scheduler.runLaterEntity(event.getPlayer(), () -> welcomeMenu.open(event.getPlayer()), () -> { }, 30L);
            }
        }
    }

    private void routeJoinSpawn(final org.bukkit.entity.Player player, final boolean firstJoin) {
        final long revision = configurations.revision();
        final String reason = firstJoin ? "first-join-spawn" : "returning-player-spawn";
        joinDestination(firstJoin).ifPresent(target -> scheduler.runLaterEntity(player,
                () -> {
                    final java.util.function.BooleanSupplier current = () -> configurations.revision() == revision
                            && joinDestination(firstJoin).filter(target::equals).isPresent();
                    if (current.getAsBoolean()) teleports.requestImmediate(player, target, reason, current);
                }, () -> { }, Math.max(1L, Math.min(100L, configurations.file("modules/spawn/config.yml")
                        .getLong("join-teleport-delay-ticks", 1L)))));
    }

    private Optional<com.dravorax.essentialsdx.api.model.StoredLocation> joinDestination(final boolean firstJoin) {
        final org.bukkit.configuration.file.FileConfiguration spawn =
                configurations.file("modules/spawn/config.yml");
        if (!spawn.getBoolean("enabled", true)) return Optional.empty();
        final Optional<com.dravorax.essentialsdx.api.model.StoredLocation> destination;
        if (firstJoin && spawn.getBoolean("first-join.enabled", true)) {
            destination = locations.firstSpawn().or(() ->
                    spawn.getBoolean("first-join.fallback-to-regular-spawn", true)
                            ? locations.spawn() : Optional.empty());
        } else if (!firstJoin) {
            final String mode = spawn.getString("returning-players.mode", "KEEP_LOCATION")
                    .trim().toUpperCase(Locale.ROOT);
            destination = switch (mode) {
                case "SPAWN" -> locations.spawn();
                case "FIRST_SPAWN" -> locations.firstSpawn().or(() ->
                        spawn.getBoolean("returning-players.fallback-to-regular-spawn", true)
                                ? locations.spawn() : Optional.empty());
                default -> Optional.empty();
            };
        } else {
            return Optional.empty();
        }
        return destination;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(final PlayerQuitEvent event) {
        profiles.quitDurably(event.getPlayer().getUniqueId(), event.getPlayer().getName(), Instant.now().toEpochMilli())
                .exceptionally(failure -> { org.bukkit.Bukkit.getLogger().warning("[EssentialsDX] Quit profile was not committed; the previous durable metadata remains active."); return null; });
        if (!configurations.file("modules/joinquit/config.yml").getBoolean("enabled", true)
                || hiddenPresence(event.getPlayer())
                || event.getPlayer().hasPermission(configurations.file("modules/joinquit/config.yml")
                .getString("silent-permission", "essentialsdx.joinquit.silent"))) {
            event.setQuitMessage(null);
            return;
        }
        event.setQuitMessage(messages.legacy(configurations.file("modules/joinquit/config.yml")
                .getString("quit-message", "<red>− <player></red>"),
                Map.of("player", event.getPlayer().getName())));
    }

    private boolean hiddenPresence(org.bukkit.entity.Player player) {
        return users.vanished(player.getUniqueId()) && configurations.file("modules/vanish/config.yml")
                .getBoolean("hide-join-quit-messages", true);
    }
}
