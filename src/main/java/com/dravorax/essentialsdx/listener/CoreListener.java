package com.dravorax.essentialsdx.listener;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.api.service.TpaService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class CoreListener implements Listener {
    private final JavaPlugin plugin;
    private final TeleportCoordinator teleports;
    private final TpaService tpa;
    private final UserStateService users;
    private final RegionProviderRegistry regions;
    private final PlatformScheduler scheduler;
    private com.dravorax.essentialsdx.config.ConfigurationManager configurations;

    public CoreListener(final JavaPlugin plugin, final TeleportCoordinator teleports, final TpaService tpa,
                        final UserStateService users, final RegionProviderRegistry regions,
                        final PlatformScheduler scheduler, final com.dravorax.essentialsdx.config.ConfigurationManager configurations) {
        this(plugin, teleports, tpa, users, regions, scheduler); this.configurations = configurations;
    }

    public CoreListener(final JavaPlugin plugin, final TeleportCoordinator teleports, final TpaService tpa,
                        final UserStateService users, final RegionProviderRegistry regions,
                        final PlatformScheduler scheduler) {
        this.plugin = plugin;
        this.teleports = teleports;
        this.tpa = tpa;
        this.users = users;
        this.regions = regions;
        this.scheduler = scheduler;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(final PlayerMoveEvent event) {
        if (event.getTo() != null) {
            teleports.onMove(event.getPlayer(), event.getTo());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(final PlayerTeleportEvent event) {
        users.previousLocation(event.getPlayer().getUniqueId(), StoredLocation.from(
                event.getFrom(), regions.active().currentRegion(event.getPlayer()), null));
    }

    @EventHandler
    public void onQuit(final PlayerQuitEvent event) {
        final UUID playerId = event.getPlayer().getUniqueId();
        teleports.removePlayer(event.getPlayer());
        tpa.removePlayer(playerId);
        users.removeEphemeral(playerId);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(final EntityDamageEvent event) {
        if ((configurations == null || configurations.file("modules/utility/config.yml").getBoolean("enabled", true))
                && event.getEntity() instanceof Player player && users.god(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCombatDamage(final EntityDamageEvent event) {
        if (event.isCancelled() || event.getFinalDamage() <= 0 || !(event.getEntity() instanceof Player victim)) return;
        // DamageSource attributes projectiles to their shooter without touching a foreign
        // projectile's mutable state. The attacker may be in a different Folia region.
        if (!(event.getDamageSource().getCausingEntity() instanceof Player attacker) || attacker == victim) return;
        teleports.onCombat(victim);
        scheduler.runEntity(attacker, () -> teleports.onCombat(attacker), () -> { });
    }

    @EventHandler
    public void onJoin(final PlayerJoinEvent event) {
        final Player joining = event.getPlayer();
        users.beginSession(joining.getUniqueId());
        for (final UUID vanishedId : users.vanishedPlayers()) {
            final Player vanished = Bukkit.getPlayer(vanishedId);
            if (vanished != null) com.dravorax.essentialsdx.user.VanishVisibility.refresh(plugin, joining, vanished, users, configurations);
        }
        if (users.vanished(joining.getUniqueId()) || users.takeVanishReveal(joining.getUniqueId())) {
            for (final Player viewer : Bukkit.getOnlinePlayers()) {
                if (!viewer.equals(joining)) {
                    scheduler.runEntity(viewer, () -> {
                        com.dravorax.essentialsdx.user.VanishVisibility.refresh(plugin, viewer, joining, users, configurations);
                    }, () -> { });
                }
            }
        }
    }
}
