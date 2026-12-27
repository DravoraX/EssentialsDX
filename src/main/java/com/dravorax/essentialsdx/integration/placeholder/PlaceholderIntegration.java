package com.dravorax.essentialsdx.integration.placeholder;

import com.dravorax.essentialsdx.api.service.HomeService;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.user.UserStateService;
import org.bukkit.plugin.java.JavaPlugin;

/** Isolates all optional PlaceholderAPI linkage from the main plugin class. */
public final class PlaceholderIntegration {
    private PlaceholderIntegration() { }

    public static Runnable register(final JavaPlugin plugin, final ConfigurationManager configurations,
                                    final HomeService homes, final RegionProviderRegistry regions,
                                    final UserStateService users) {
        final EssentialsDxPlaceholderExpansion expansion = new EssentialsDxPlaceholderExpansion(
                plugin, configurations, homes, regions, users);
        if (!expansion.register()) {
            plugin.getLogger().warning("PlaceholderAPI was detected, but the EssentialsDX expansion did not register.");
            return () -> { };
        }
        plugin.getLogger().info("PlaceholderAPI expansion registered (6 placeholders).");
        return expansion::unregister;
    }
}
