package com.dravorax.essentialsdx.listener;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.command.StaffCommands;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.junit.jupiter.api.Test;

@SuppressWarnings("deprecation")
final class StaffListenerTest {
    @Test void commandSpyAndStaffAuditRedactPrivateMessageBodies() {
        for (String command : new String[]{"/msg Target private-body", "/essentialsdx:pm Target private-body",
                "/r private-body", "/minecraft:w Target private-body", "/sudo Staff tell Target private-body"}) {
            assertTrue(StaffListener.auditedCommand(command).endsWith("[arguments redacted]"), command);
        }
    }
    @Test
    void passwordsAndTokensAreRedactedIncludingNamespacedAndNestedCommands() {
        for (String command : new String[]{"/login hunter2", "/AuthMe:LOGIN hunter2", "/register hunter2 hunter2",
                "/sudo Target /login hunter2", "/execute run authme:login hunter2",
                "/service connect --token=hunter2", "/service --password hunter2"}) {
            String audited = StaffListener.auditedCommand(command);
            assertTrue(audited.endsWith("[arguments redacted]"), command);
            assertFalse(audited.contains("hunter2"), command);
        }
    }

    @Test
    void evidenceLinksAndNotesAreRedactedIncludingNestedAndNamespacedCommands() {
        assertEquals("essentialsdx:clearhistory [arguments redacted]",
                StaffListener.auditedCommand("/essentialsdx:clearhistory Steve restricted archive reason"));
        assertEquals("clearhistory [arguments redacted]",
                StaffListener.auditedCommand("/clearhistory Steve confirm example-audit-token"));
        for (String command : new String[]{
                "/punish Target --evidence https://example.invalid/private-case",
                "/essentialsdx:tempban Target 1d Spam --EVIDENCE https://example.invalid/private-case",
                "/warn Target Spam --evidence private-case notes containing sensitive information",
                "/ban Target private-case narrative",
                "/essentialsdx:unban Target private-case appeal review",
                "/essentialsdx:banip Target 1h private-case reason",
                "/essentialsdx:freeze Target private-case narrative",
                "/unfreeze Target private-case review",
                "/essentialsdx:jail Target private-case reason",
                "/unjail Target private-case review",
                "/unbanip 00000000-0000-0000-0000-000000000000 private-case review",
                "/sudo Target /ban Other --evidence private-case",
                "/execute as Target run essentialsdx:ban Other --evidence private-case",
                "/punish Target --evidence=private-case",
                "/punish Target\t--evidence\tprivate-case"}) {
            final String audited = StaffListener.auditedCommand(command);
            assertTrue(audited.endsWith("[arguments redacted]"), command);
            assertFalse(audited.contains("private-case"), command);
            assertFalse(audited.contains("sensitive information"), command);
        }
    }

    @Test
    void caseEvidenceReportsAndAppealsArePrivateIncludingNestedCommands() {
        for (String command : new String[]{"/report Target private-case details", "/cases evidence id private-case",
                "/essentialsdx:cases appeal id private-case", "/cases note id private-case",
                "/sudo Staff /cases view private-case", "/execute run essentialsDX:REPORT Target private-case"}) {
            assertTrue(StaffListener.auditedCommand(command).endsWith("[arguments redacted]"), command);
            assertFalse(StaffListener.auditedCommand(command).contains("private-case"), command);
        }
    }

    @Test
    void evidenceWordWithoutSensitiveOptionDoesNotHideOrdinaryAuditReason() {
        assertEquals("warn Target Discuss evidence with staff",
                StaffListener.auditedCommand("/warn Target Discuss evidence with staff"));
    }

    @Test
    void ordinaryActionsRemainUsefulWithoutAllowingLogLineInjection() {
        assertEquals("kick Target Spam", StaffListener.auditedCommand("/kick Target Spam"));
        assertEquals("say first second third", StaffListener.auditedCommand("/say first\nsecond\rthird"));
    }

    @Test void commandSpyKeepsStaffChatOutOfSeparateCommandSpyChannel() {
        assertEquals("sc [arguments redacted]", StaffListener.auditedCommand("/sc private-staff-message"));
        assertEquals("EssentialsDX:staffchat [arguments redacted]",
                StaffListener.auditedCommand("/EssentialsDX:staffchat private-staff-message"));
    }

    @Test void aQueuedStaffChatMessageCannotBecomePublicOrSurviveAChangedSession() {
        var users = new UserStateService();
        var configs = mock(ConfigurationManager.class);
        var scheduler = mock(PlatformScheduler.class);
        var messages = mock(MessageService.class);
        var player = mock(Player.class);
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        users.staffChat(id, true);
        var tasks = new ArrayDeque<Runnable>();
        doAnswer(call -> { tasks.add(call.getArgument(1)); return null; })
                .when(scheduler).runEntity(eq(player), any(), any());
        Map<UUID, Object> authorities = new HashMap<>();
        authorities.put(id, new Object());
        var commands = new StaffCommands(authorities::get, users, configs, scheduler, messages);
        var listener = new StaffListener(users, commands, configs, scheduler, messages);

        var chat = new AsyncPlayerChatEvent(true, player, "Staff only", new HashSet<>());
        listener.onChat(chat);
        assertTrue(chat.isCancelled());
        authorities.put(id, new Object());
        tasks.removeFirst().run();

        verifyNoInteractions(messages);
    }

    @Test void commandSpyRetestsTheSourceStampOnTheRecipientOwner() {
        var users = new UserStateService();
        var configs = mock(ConfigurationManager.class);
        when(configs.file(any())).thenReturn(new YamlConfiguration());
        var scheduler = mock(PlatformScheduler.class);
        var messages = mock(MessageService.class);
        var actor = mock(Player.class);
        var spy = mock(Player.class);
        var actorId = UUID.randomUUID();
        var spyId = UUID.randomUUID();
        when(actor.getUniqueId()).thenReturn(actorId);
        when(actor.getName()).thenReturn("Actor");
        when(spy.getUniqueId()).thenReturn(spyId);
        when(spy.hasPermission("essentialsdx.command.commandspy")).thenReturn(true);
        users.toggleCommandSpy(spyId);
        var tasks = new ArrayDeque<Runnable>();
        doAnswer(call -> { tasks.add(call.getArgument(1)); return null; })
                .when(scheduler).runEntity(eq(spy), any(), any());
        Map<UUID, Object> authorities = new HashMap<>();
        authorities.put(actorId, new Object());
        authorities.put(spyId, new Object());
        var commands = new StaffCommands(authorities::get, users, configs, scheduler, messages);
        var listener = new StaffListener(users, commands, configs, scheduler, messages);

        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayer(spyId)).thenReturn(spy);
            var command = new PlayerCommandPreprocessEvent(actor, "/home base", new HashSet<>());
            listener.onCommand(command);
            authorities.remove(actorId);
            tasks.removeFirst().run();
            verifyNoInteractions(messages);

            authorities.put(actorId, new Object());
            listener.onCommand(command);
            tasks.removeFirst().run();
            verify(messages).sendRaw(eq(spy), any(), eq(Map.of("player", "Actor", "command", "home base")));
        }
    }
}
