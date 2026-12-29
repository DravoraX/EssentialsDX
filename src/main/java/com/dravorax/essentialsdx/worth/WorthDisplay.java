package com.dravorax.essentialsdx.worth;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.SellService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Optional backend integration, isolated from PacketEvents types when it is absent. */
public final class WorthDisplay {
    private WorthDisplay() { }

    public static Runnable start(JavaPlugin plugin, ConfigurationManager configs, PlatformScheduler scheduler,
                                 SellService selling) {
        if (!Bukkit.getPluginManager().isPluginEnabled("packetevents")) {
            if (selling.worthPricing().isPresent()) {
                plugin.getLogger().info("Worth tooltips require PacketEvents for Spigot on this server.");
            }
            return () -> { };
        }

        final Runnable releasePackets;
        try {
            releasePackets = WorthPackets.register(selling, plugin.getLogger());
        } catch (RuntimeException | LinkageError failure) {
            plugin.getLogger().log(Level.WARNING, "Could not enable the optional Worth tooltips.", failure);
            return () -> { };
        }

        var previous = new AtomicReference<>(selling.worthPricing());
        var stopWatching = configs.onReload(() -> {
            var current = selling.worthPricing();
            if (current.equals(previous.getAndSet(current))) return;
            scheduler.runGlobal(() -> {
                for (Player player : Bukkit.getOnlinePlayers()) {
                    scheduler.runEntity(player, player::updateInventory, () -> { });
                }
            });
        });
        return () -> {
            stopWatching.run();
            releasePackets.run();
        };
    }
}
