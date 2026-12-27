package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.bukkit.entity.Player;

/** Each server alias is an explicitly reviewed managed spawn location. */
final class RegionalServerCommands {
    private static final String CONFIG = "modules/network/config.yml";
    private static final String DESTINATIONS = "regional-destinations";
    private static final Pattern ALIAS = Pattern.compile("[a-z][a-z0-9_-]{0,31}");
    private final RegionalSettings settings;
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final RegionalTravel travel;
    private final RegionalSpawns spawns;

    RegionalServerCommands(RegionalSettings settings, ConfigurationManager configs, PlatformScheduler scheduler,
                           MessageService messages, RegionalTravel travel, RegionalSpawns spawns) {
        this.settings = settings;
        this.configs = configs;
        this.scheduler = scheduler;
        this.messages = messages;
        this.travel = travel;
        this.spawns = spawns;
    }

    boolean command(CommandContext context) {
        if (context.arguments().length != 1) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/server <name>"));
            return true;
        }
        String alias = context.lowerArgument(0);
        context.player().ifPresent(player -> scheduler.runEntity(player, () -> {
            if (!allowed(player)) {
                messages.send(player, "error.action-recheck");
                return;
            }
            var choice = destination(alias);
            if (choice == null || !cardAllowed(player, choice)) {
                travel.say(player, "server-alias-unavailable", "<orange>That managed destination is unavailable. Use tab completion to see the available aliases.</orange>");
                return;
            }
            spawns.go(player, "SERVER", choice, () -> allowed(player) && choice.equals(destination(alias)) && cardAllowed(player, choice));
        }, () -> { }));
        return true;
    }

    List<String> complete(CommandContext context) {
        if (context.arguments().length > 1 || !(context.sender() instanceof Player player) || !allowed(player)) return List.of();
        var aliases = configs.file(CONFIG).getConfigurationSection(DESTINATIONS);
        if (aliases == null) return List.of();
        return aliases.getKeys(false).stream().filter(alias -> {
            var choice = destination(alias);
            return choice != null && cardAllowed(player, choice);
        }).sorted().toList();
    }

    private RegionalSettings.Destination destination(String alias) {
        if (!ALIAS.matcher(alias).matches()) return null;
        Object mapped = configs.file(CONFIG).get(DESTINATIONS + "." + alias);
        return mapped instanceof String id ? settings.destinations().get(id) : null;
    }

    private boolean allowed(Player player) {
        var network = configs.file(CONFIG);
        return player.isOnline() && player.hasPermission("essentialsdx.command.server")
                && network.getBoolean("enabled", true) && network.getBoolean("commands.server", true)
                && configs.file(RegionalSettings.FILE).getBoolean("enabled", false);
    }

    private static boolean cardAllowed(Player player, RegionalSettings.Destination choice) {
        return choice.permission().isBlank() || player.hasPermission(choice.permission());
    }
}
