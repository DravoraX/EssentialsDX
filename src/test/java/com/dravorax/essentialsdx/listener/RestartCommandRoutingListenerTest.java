package com.dravorax.essentialsdx.listener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import org.bukkit.Server;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.junit.jupiter.api.Test;

class RestartCommandRoutingListenerTest {
    private final RestartCommandRoutingListener routing = new RestartCommandRoutingListener();

    @Test
    void routesUnqualifiedPlayerRestartAndKeepsArguments() {
        final Player player = mock(Player.class);
        final Server server = mock(Server.class);
        when(player.getServer()).thenReturn(server);
        when(server.getOnlinePlayers()).thenReturn(List.of());
        final PlayerCommandPreprocessEvent event = new PlayerCommandPreprocessEvent(
                player, "/ReStArT confirm");

        routing.onPlayerCommand(event);

        assertEquals("/essentialsdx:restart confirm", event.getMessage());
    }

    @Test
    void routesUnqualifiedConsoleRestartButLeavesNamespacesAlone() {
        final ServerCommandEvent restart = new ServerCommandEvent(mock(ConsoleCommandSender.class), "restart");
        routing.onServerCommand(restart);
        assertEquals("essentialsdx:restart", restart.getCommand());

        final ServerCommandEvent nativeRestart = new ServerCommandEvent(
                mock(ConsoleCommandSender.class), "bukkit:restart");
        routing.onServerCommand(nativeRestart);
        assertEquals("bukkit:restart", nativeRestart.getCommand());
    }
}
