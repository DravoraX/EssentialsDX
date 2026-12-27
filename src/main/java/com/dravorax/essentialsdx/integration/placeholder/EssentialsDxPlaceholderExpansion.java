package com.dravorax.essentialsdx.integration.placeholder;

import com.dravorax.essentialsdx.api.service.HomeService;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.Locale;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

final class EssentialsDxPlaceholderExpansion extends PlaceholderExpansion {
    private final JavaPlugin plugin;
    private final ConfigurationManager configurations;
    private final HomeService homes;
    private final RegionProviderRegistry regions;
    private final UserStateService users;

    EssentialsDxPlaceholderExpansion(final JavaPlugin plugin, final ConfigurationManager configurations,
                                     final HomeService homes, final RegionProviderRegistry regions) {
        this(plugin, configurations, homes, regions, new UserStateService());
    }

    EssentialsDxPlaceholderExpansion(final JavaPlugin plugin, final ConfigurationManager configurations,
                                     final HomeService homes, final RegionProviderRegistry regions,
                                     final UserStateService users) {
        this.plugin = plugin;
        this.configurations = configurations;
        this.homes = homes;
        this.regions = regions;
        this.users = users;
    }

    @Override
    public String getIdentifier() {
        return "essentialsdx";
    }

    @Override
    public String getAuthor() {
        return "DravoraX";
    }

    @Override
    public String getVersion() {
        return plugin.getDescription().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onPlaceholderRequest(final Player player, final String identifier) {
        return switch (identifier.toLowerCase(Locale.ROOT)) {
            case "homes" -> player == null ? "0" : Integer.toString(homes.list(player.getUniqueId()).size());
            case "home_limit_default" -> Integer.toString(Math.max(0, configurations.file("config.yml")
                    .getInt("homes.default-limit", 3)));
            case "region_provider" -> regions.active().id();
            case "version" -> getVersion();
            case "vanished" -> player != null && users.vanished(player.getUniqueId()) ? "yes" : "no";
            case "afk" -> player != null && users.afk(player.getUniqueId()) ? "yes" : "no";
            default -> null;
        };
    }
}
