package com.dravorax.essentialsdx.listener;

import java.util.Locale;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;

/** Ensures Paper's built-in label cannot bypass EssentialsDX's confirmation gate. */
public final class RestartCommandRoutingListener implements Listener {
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlayerCommand(final PlayerCommandPreprocessEvent event) {
        final String command = event.getMessage().trim();
        if (root(command).equals("restart")) {
            event.setMessage("/essentialsdx:restart" + command.substring("/restart".length()));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onServerCommand(final ServerCommandEvent event) {
        final String command = event.getCommand().trim();
        if (root('/' + command).equals("restart")) {
            event.setCommand("essentialsdx:restart" + command.substring("restart".length()));
        }
    }

    private static String root(final String command) {
        final String normalized = command.toLowerCase(Locale.ROOT);
        final int space = normalized.indexOf(' ');
        return normalized.substring(1, space < 0 ? normalized.length() : space);
    }
}
