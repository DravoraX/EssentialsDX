package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.api.service.WarpService;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.storage.LocationRepository;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class HubCommands {
    private final JavaPlugin plugin;
    private final ConfigurationManager configurations;
    private final LocationRepository locations;
    private final WarpService warps;
    private final TeleportCoordinator teleports;
    private final MessageService messages;

    public HubCommands(final JavaPlugin plugin, final ConfigurationManager configurations,
                       final LocationRepository locations, final WarpService warps,
                       final TeleportCoordinator teleports, final MessageService messages) {
        this.plugin = plugin;
        this.configurations = configurations;
        this.locations = locations;
        this.warps = warps;
        this.teleports = teleports;
        this.messages = messages;
    }

    public boolean hub(final CommandContext context) {
        final Player player = context.player().orElse(null);
        if (player == null) {
            return true;
        }
        final String mode = configurations.file("modules/hub/config.yml")
                .getString("mode", "SPAWN").toUpperCase(java.util.Locale.ROOT);
        if (mode.equals("PROXY")) {
            return proxy(player);
        }
        if (mode.equals("WARP")) {
            final String name = configurations.file("modules/hub/config.yml").getString("warp-name", "hub");
            if (!warpAllowed(player, name)) {
                messages.send(player, "general.feature-unavailable", Map.of("feature", "Hub warp")); return true;
            }
            final var destination = warps.find(name);
            if (destination.isEmpty()) messages.send(player, "hub.missing");
            else teleports.request(player, destination.get(), "hub", () ->
                    configurations.file("modules/hub/config.yml").getString("mode", "SPAWN").equalsIgnoreCase("WARP")
                    && name.equals(configurations.file("modules/hub/config.yml").getString("warp-name", "hub"))
                    && warpAllowed(player, name) && warps.find(name).filter(destination.get()::equals).isPresent());
            return true;
        }
        final Optional<StoredLocation> destination = locations.spawn();
        if (destination.isEmpty()) {
            messages.send(player, "hub.missing");
        } else {
            teleports.request(player, destination.get(), "hub");
        }
        return true;
    }

    private boolean warpAllowed(Player player, String name) {
        var config = configurations.file("modules/warps/config.yml");
        return config.getBoolean("enabled", true) && config.getBoolean("commands.warp", true)
                && com.dravorax.essentialsdx.warp.WarpMenuOptions.allowed(player, name,
                        configurations.file(com.dravorax.essentialsdx.warp.WarpMenuOptions.FILE));
    }

    private boolean proxy(final Player player) {
        if (teleports.blockedByModeration(player)) return true;
        final String server = configurations.file("modules/hub/config.yml")
                .getString("proxy-server", "lobby");
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             DataOutputStream output = new DataOutputStream(bytes)) {
            output.writeUTF("Connect");
            output.writeUTF(server);
            player.sendPluginMessage(plugin, "BungeeCord", bytes.toByteArray());
            messages.send(player, "hub.connecting", Map.of("server", server));
        } catch (final IOException exception) {
            messages.send(player, "error.internal", Map.of("reference", "hub-io"));
        }
        return true;
    }
}
