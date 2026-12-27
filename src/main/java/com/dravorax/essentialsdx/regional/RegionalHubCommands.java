package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.Locale;
import java.util.Map;
import org.bukkit.entity.Player;

/** Hub locations are selected through managed destinations, including on a proxy network. */
final class RegionalHubCommands {
    static final String CONFIG = "modules/hub/config.yml";
    private static final String SPAWN = "modules/spawn/config.yml";
    private final RegionalSettings settings;
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final RegionalTravel travel;
    private final RegionalSpawns spawns;
    private final RegionalWarps warps;

    RegionalHubCommands(RegionalSettings settings, ConfigurationManager configs, PlatformScheduler scheduler,
                        MessageService messages, RegionalTravel travel, RegionalWarps warps, RegionalSpawns spawns) {
        this.settings = settings;
        this.configs = configs;
        this.scheduler = scheduler;
        this.messages = messages;
        this.travel = travel;
        this.warps = warps;
        this.spawns = spawns;
    }

    boolean command(CommandContext context) {
        if (context.arguments().length != 0) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/hub"));
            return true;
        }
        context.player().ifPresent(player -> scheduler.runEntity(player, () -> hub(player), () -> { }));
        return true;
    }

    private void hub(Player player) {
        if (!allowed(player)) {
            messages.send(player, "error.action-recheck");
            return;
        }
        switch (mode()) {
            case "SPAWN" -> spawn(player);
            case "WARP" -> warp(player);
            case "PROXY" -> travel.say(player, "hub-proxy-unavailable", "<orange>Regional hub travel requires a managed location. Ask staff to set hub mode to SPAWN or WARP.</orange>");
            default -> messages.send(player, "hub.missing");
        }
    }

    private void spawn(Player player) {
        String selected = spawnId();
        var destination = selected.isEmpty() ? null : settings.destinations().get(selected);
        if (destination == null) {
            travel.say(player, "hub-spawn-missing", "<orange>The regional hub is not set. Ask staff to choose an enabled destination in the Hub module.</orange>");
            return;
        }
        if (!spawnAvailable()) {
            messages.send(player, "general.feature-unavailable", Map.of("feature", "Regional spawn"));
            return;
        }
        spawns.go(player, "HUB", destination, () -> allowed(player) && mode().equals("SPAWN")
                && spawnAvailable() && spawnId().equals(selected));
    }

    private void warp(Player player) {
        if (warps == null) {
            messages.send(player, "general.feature-unavailable", Map.of("feature", "Shared regional hub warp"));
            return;
        }
        String selected = warpName();
        warps.hub(player, selected, () -> allowed(player) && mode().equals("WARP") && warpName().equals(selected));
    }

    private boolean allowed(Player player) {
        var config = configs.file(CONFIG);
        return player.isOnline() && player.hasPermission("essentialsdx.command.hub")
                && config.getBoolean("enabled", true) && config.getBoolean("commands.hub", true)
                && configs.file(RegionalSettings.FILE).getBoolean("enabled", false);
    }

    private boolean spawnAvailable() {
        var config = configs.file(SPAWN);
        return config.getBoolean("enabled", true) && config.getBoolean("commands.spawn", true);
    }

    private String mode() { return configs.file(CONFIG).getString("mode", "SPAWN").toUpperCase(Locale.ROOT); }
    private String spawnId() { return configs.file(CONFIG).getString("regional-spawn-destination", "").strip().toLowerCase(Locale.ROOT); }
    private String warpName() { return configs.file(CONFIG).getString("warp-name", "hub"); }
}
