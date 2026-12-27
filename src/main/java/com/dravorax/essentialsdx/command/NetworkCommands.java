package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class NetworkCommands {
    private static final String FILE = "modules/network/config.yml";
    private final JavaPlugin plugin;
    private final ConfigurationManager configurations;
    private final MessageService messages;
    private final TeleportCoordinator teleports;

    public NetworkCommands(final JavaPlugin plugin, final ConfigurationManager configurations,
                           final MessageService messages, final TeleportCoordinator teleports) {
        this.plugin = plugin;
        this.configurations = configurations;
        this.messages = messages;
        this.teleports = teleports;
    }

    public boolean server(final CommandContext context) {
        final Player player = context.player().orElse(null);
        if (player == null) {
            return true;
        }
        if (context.arguments().length != 1) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/server <name>"));
            return true;
        }
        final String requested = context.argument(0);
        final List<String> allowed = configurations.file(FILE).getStringList("servers");
        if (!configurations.file(FILE).getBoolean("allow-any-server", false)
                && allowed.stream().noneMatch(name -> name.equalsIgnoreCase(requested))) {
            messages.send(player, "network.unknown", Map.of("server", requested));
            return true;
        }
        if (teleports.blockedByModeration(player)) return true;
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             DataOutputStream output = new DataOutputStream(bytes)) {
            output.writeUTF("Connect");
            output.writeUTF(requested);
            player.sendPluginMessage(plugin, "BungeeCord", bytes.toByteArray());
            messages.send(player, "network.connecting", Map.of("server", requested));
        } catch (final IOException exception) {
            messages.send(player, "error.internal", Map.of("reference", "network-io"));
        }
        return true;
    }

    public List<String> suggestions(final CommandContext context) {
        if (context.arguments().length > 1) {
            return List.of();
        }
        return configurations.file(FILE).getStringList("servers").stream()
                .sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }
}
