package com.dravorax.essentialsdx.command;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.junit.jupiter.api.Assertions.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/** Regression coverage for the November audit repairs. */
class BetaReliabilityCommandTest {
    @Test void proxyHubAndServerDoNotSendConnectMessagesForModeratedPlayers() {
        var config=mock(ConfigurationManager.class);var file=new YamlConfiguration();
        file.set("mode","PROXY");file.set("allow-any-server",true);when(config.file(anyString())).thenReturn(file);
        var messages=mock(MessageService.class);var plugin=mock(org.bukkit.plugin.java.JavaPlugin.class);
        var travel=mock(com.dravorax.essentialsdx.teleport.TeleportCoordinator.class);var player=mock(Player.class);
        when(travel.blockedByModeration(player)).thenReturn(true);
        var hub=new HubCommands(plugin,config,null,null,travel,messages);var network=new NetworkCommands(plugin,config,messages,travel);
        var hubContext=new CommandContext(player,"hub",new String[0],messages);var serverContext=new CommandContext(player,"server",new String[]{"lobby"},messages);
        hub.hub(hubContext);network.server(serverContext);verify(player,never()).sendPluginMessage(any(),anyString(),any());
        when(travel.blockedByModeration(player)).thenReturn(false);hub.hub(hubContext);network.server(serverContext);
        verify(player,times(2)).sendPluginMessage(eq(plugin),eq("BungeeCord"),any());
    }
    @Test void deliveredPrivateMessageAcknowledgesOnlyAfterRecipientAdmission() {
        var sender=mock(Player.class);var target=mock(Player.class);var from=UUID.randomUUID();var to=UUID.randomUUID();
        when(sender.getUniqueId()).thenReturn(from);when(sender.getName()).thenReturn("Sender");
        when(target.getUniqueId()).thenReturn(to);when(target.getName()).thenReturn("Target");when(sender.canSee(target)).thenReturn(true);
        var users=new UserStateService();var configs=mock(ConfigurationManager.class);var file=new YamlConfiguration();when(configs.file(anyString())).thenReturn(file);
        users.beginSession(from);users.beginSession(to);
        var messages=mock(MessageService.class);var scheduler=mock(PlatformScheduler.class);var tasks=new ArrayDeque<Runnable>();
        doAnswer(c->{tasks.add(c.getArgument(1));return null;}).when(scheduler).runEntity(any(),any(),any());
        var commands=new MessagingCommands(users,scheduler,messages,configs);
        try(var bukkit=mockStatic(Bukkit.class)) {
            bukkit.when(()->Bukkit.getPlayerExact("Target")).thenReturn(target);
            commands.message(new CommandContext(sender,"msg",new String[]{"Target","Private text"},messages));
            verify(messages,never()).send(eq(sender),eq("messaging.sent"),anyMap());assertTrue(users.replyTarget(from).isEmpty());
            tasks.remove().run();verify(messages).send(eq(target),eq("messaging.received"),anyMap());
            assertEquals(Optional.of(to),users.replyTarget(from));tasks.remove().run();
            verify(messages).send(eq(sender),eq("messaging.sent"),anyMap());assertTrue(tasks.isEmpty());
        }
    }
    @Test void removingExternalAcknowledgementCancelsPreviouslyApprovedCountdown() {
        var fixture=new RestartServiceTest.Fixture();fixture.start();
        var changed=new YamlConfiguration();changed.set("enabled",true);changed.set("commands.restart",true);
        changed.set("restart.mode","EXTERNAL");changed.set("restart.external-restart-confirmed",false);
        when(fixture.configs.file(anyString())).thenReturn(changed);
        fixture.finish();
        // Display settings remain snapshotted. Live supervisor authorization is required at handoff.
        verify(fixture.server,never()).shutdown();
    }
    @Test void queuedPrivateMessageMustRespectIgnoreEnabledBeforeRecipientDelivery() {
        var sender=mock(Player.class);var target=mock(Player.class);var from=UUID.randomUUID();var to=UUID.randomUUID();
        when(sender.getUniqueId()).thenReturn(from);when(sender.getName()).thenReturn("Sender");when(target.getUniqueId()).thenReturn(to);when(target.getName()).thenReturn("Target");when(sender.canSee(target)).thenReturn(true);
        var users=new UserStateService();var configs=mock(ConfigurationManager.class);when(configs.file(anyString())).thenReturn(new YamlConfiguration());
        users.beginSession(from);users.beginSession(to);
        var messages=mock(MessageService.class);var scheduler=mock(PlatformScheduler.class);var tasks=new ArrayList<Runnable>();
        doAnswer(c->{tasks.add(c.getArgument(1));return null;}).when(scheduler).runEntity(eq(target),any(),any());
        var commands=new MessagingCommands(users,scheduler,messages,configs);
        try(var bukkit=mockStatic(Bukkit.class)) {
            bukkit.when(()->Bukkit.getPlayerExact("Target")).thenReturn(target);
            commands.message(new CommandContext(sender,"msg",new String[]{"Target","Private text"},messages));
            assertEquals(1,tasks.size());users.toggleIgnore(to,from);tasks.getFirst().run();
            verify(messages,never()).send(eq(target),eq("messaging.received"),anyMap());
        }
    }

    @Test void retiredDeliveryCannotClearUnrelatedRecipientStateOrRestoreAnOldReply() {
        var sender = mock(Player.class);
        var target = mock(Player.class);
        UUID from = UUID.randomUUID(), to = UUID.randomUUID();
        when(sender.getUniqueId()).thenReturn(from);
        when(target.getUniqueId()).thenReturn(to);
        when(sender.getName()).thenReturn("Sender");
        when(target.getName()).thenReturn("Target");
        when(sender.canSee(target)).thenReturn(true);
        var users = new UserStateService();
        users.beginSession(from);
        users.beginSession(to);
        users.automaticTpa(to, true);
        var configs = mock(ConfigurationManager.class);
        when(configs.file(anyString())).thenReturn(new YamlConfiguration());
        var messages = mock(MessageService.class);
        var scheduler = mock(PlatformScheduler.class);
        var delivery = new ArrayDeque<Runnable>();
        var rejected = new ArrayDeque<Runnable>();
        doAnswer(call -> {
            delivery.add(call.getArgument(1));
            rejected.add(call.getArgument(2));
            return null;
        }).when(scheduler).runEntity(eq(target), any(), any());
        var commands = new MessagingCommands(users, scheduler, messages, configs);
        var context = new CommandContext(sender, "msg", new String[]{"Target", "private-body"}, messages);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayerExact("Target")).thenReturn(target);
            commands.message(context);
            rejected.remove().run();
            delivery.remove();
            assertTrue(users.automaticTpa(to));
            commands.message(context);
            users.removeEphemeral(from);
            users.beginSession(from);
            delivery.remove().run();
            verify(messages, never()).send(eq(target), eq("messaging.received"), anyMap());
            assertTrue(users.replyTarget(from).isEmpty());
            assertTrue(users.replyTarget(to).isEmpty());
        }
    }
}
