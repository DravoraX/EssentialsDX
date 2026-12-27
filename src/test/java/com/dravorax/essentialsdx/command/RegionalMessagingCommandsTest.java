package com.dravorax.essentialsdx.command;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class RegionalMessagingCommandsTest {
    @Test
    void messagesAndSpyCopiesStayInTheAdmittedWorkerSessions() {
        var users = new UserStateService();
        var configs = mock(ConfigurationManager.class);
        when(configs.file(any())).thenReturn(new YamlConfiguration());
        var scheduler = mock(PlatformScheduler.class);
        var messages = mock(MessageService.class);
        var actor = mock(Player.class);
        var target = mock(Player.class);
        var spy = mock(Player.class);
        UUID actorId = UUID.randomUUID(), targetId = UUID.randomUUID(), spyId = UUID.randomUUID();
        when(actor.getUniqueId()).thenReturn(actorId);
        when(actor.getName()).thenReturn("Actor");
        when(actor.canSee(target)).thenReturn(true);
        when(target.getUniqueId()).thenReturn(targetId);
        when(target.getName()).thenReturn("Target");
        when(spy.hasPermission("essentialsdx.command.socialspy")).thenReturn(true);
        users.beginSession(actorId);
        users.beginSession(targetId);
        users.beginSession(spyId);
        users.toggleSocialSpy(spyId);
        Map<UUID, Object> authorities = new HashMap<>(Map.of(actorId, new Object(), targetId, new Object(),
                spyId, new Object()));
        var commands = new MessagingCommands(users, scheduler, messages, configs, authorities::get);
        var targetTasks = new ArrayDeque<Runnable>();
        var spyTasks = new ArrayDeque<Runnable>();
        doAnswer(call -> { targetTasks.add(call.getArgument(1)); return null; })
                .when(scheduler).runEntity(eq(target), any(), any());
        doAnswer(call -> { spyTasks.add(call.getArgument(1)); return null; })
                .when(scheduler).runEntity(eq(spy), any(), any());

        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayerExact("Target")).thenReturn(target);
            bukkit.when(() -> Bukkit.getPlayer(spyId)).thenReturn(spy);
            var command = new CommandContext(actor, "msg", new String[]{"Target", "private"}, messages);

            commands.message(command);
            authorities.put(actorId, new Object());
            targetTasks.removeFirst().run();
            verify(messages, never()).send(eq(target), eq("messaging.received"), anyMap());

            commands.message(command);
            targetTasks.removeFirst().run();
            verify(messages).send(target, "messaging.received", Map.of("player", "Actor", "message", "private"));
            authorities.remove(spyId);
            spyTasks.removeFirst().run();
            verify(messages, never()).sendRaw(eq(spy), any(), anyMap());

            authorities.put(spyId, new Object());
            commands.message(command);
            targetTasks.removeFirst().run();
            spyTasks.removeFirst().run();
            verify(messages).sendRaw(eq(spy), any(),
                    eq(Map.of("sender", "Actor", "target", "Target", "message", "private")));
        }
    }
}
