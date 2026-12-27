package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.PlayerProfileRepository;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DeferredStaffCommandsTest {
    private static final class Fixture implements AutoCloseable {
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final MessageService messages = mock(MessageService.class);
        final Player actor = mock(Player.class), target = mock(Player.class);
        final YamlConfiguration staff = new YamlConfiguration(), nicknames = new YamlConfiguration();
        final ArrayDeque<Runnable> actorTasks = new ArrayDeque<>(), targetTasks = new ArrayDeque<>();
        final Map<String, Boolean> permissions = new HashMap<>();
        final Map<UUID, Object> authorities = new HashMap<>();
        final org.mockito.MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        final StaffCommands commands;
        final NicknameCommands names = new NicknameCommands(mock(PlayerProfileRepository.class), new UserStateService(), configs, scheduler, messages);
        String owner = "actor";
        long revision = 1;
        int mutations, reads;
        boolean glowing, actorOnline = true, targetOnline = true, commandAccepted = true;
        double maximumHealth = 20;

        Fixture() { this(false); }

        Fixture(boolean regional) {
            var users = new UserStateService();
            java.util.function.ToDoubleFunction<Player> health = player -> {
                assertEquals("target", owner, "Maximum health must be sampled on target owner");
                assertSame(target, player); return maximumHealth;
            };
            commands = regional ? new StaffCommands(users, configs, scheduler, messages, authorities::get, health)
                    : new StaffCommands(users, configs, scheduler, messages, health);
            when(actor.getUniqueId()).thenReturn(UUID.randomUUID()); when(target.getUniqueId()).thenReturn(UUID.randomUUID());
            authorities.put(actor.getUniqueId(), new Object()); authorities.put(target.getUniqueId(), new Object());
            when(actor.getName()).thenReturn("Actor"); when(target.getName()).thenReturn("Target");
            when(actor.canSee(target)).thenReturn(true);
            when(configs.revision()).thenAnswer(call -> revision);
            when(configs.file("modules/staff/config.yml")).thenReturn(staff);
            when(configs.file("modules/nicknames/config.yml")).thenReturn(nicknames);
            bukkit.when(() -> Bukkit.getPlayerExact("Target")).thenReturn(target);
            bukkit.when(() -> Bukkit.getPlayerExact("Actor")).thenReturn(actor);
            doAnswer(call -> { assertEquals("actor", owner, "Permission provider must run on actor owner");
                return permissions.getOrDefault(call.getArgument(0), true); }).when(actor).hasPermission(anyString());
            doAnswer(call -> { fail("Target's permission provider is not the actor's authorization"); return false; })
                    .when(target).hasPermission(anyString());
            doAnswer(call -> { actorTasks.add(() -> { if (actorOnline) call.<Runnable>getArgument(1).run();
                else call.<Runnable>getArgument(2).run(); }); return null; })
                    .when(scheduler).runEntity(eq(actor), any(), any());
            doAnswer(call -> { targetTasks.add(() -> { if (targetOnline) call.<Runnable>getArgument(1).run();
                else call.<Runnable>getArgument(2).run(); }); return null; })
                    .when(scheduler).runEntity(eq(target), any(), any());
            doAnswer(call -> { assertEquals("actor", owner, "Reply must run on actor owner"); return null; })
                    .when(messages).send(eq(actor), anyString());
            doAnswer(call -> { assertEquals("actor", owner, "Reply must run on actor owner"); return null; })
                    .when(messages).send(eq(actor), anyString(), anyMap());
            doAnswer(call -> { assertEquals("actor", owner, "Private snapshot must return to actor owner"); return null; })
                    .when(messages).sendUnprefixed(eq(actor), anyString(), anyMap());
            doAnswer(call -> { assertEquals("target", owner); return glowing; }).when(target).isGlowing();
            doAnswer(call -> { assertEquals("target", owner); glowing = call.getArgument(0); mutations++; return null; })
                    .when(target).setGlowing(anyBoolean());
            doAnswer(call -> { assertEquals("target", owner); mutations++; return commandAccepted; })
                    .when(target).performCommand(anyString());
            World world = mock(World.class); when(world.getName()).thenReturn("world");
            doAnswer(call -> { assertEquals("target", owner); reads++; return world; }).when(target).getWorld();
            doAnswer(call -> { assertEquals("target", owner); return new Location(world, 512, 70, 0); }).when(target).getLocation();
            doAnswer(call -> { assertEquals("target", owner); return 17D; }).when(target).getHealth();
            doAnswer(call -> { assertEquals("target", owner); return GameMode.SURVIVAL; }).when(target).getGameMode();
            doAnswer(call -> { assertEquals("target", owner); return 35; }).when(target).getPing();
        }
        void request(String command) {
            var args = command.equals("sudo") ? new String[]{"Target", "ping"} : new String[]{"Target"};
            var context = new CommandContext(actor, command, args, messages);
            switch (command) { case "glow" -> names.glow(context); case "sudo" -> commands.sudo(context); default -> commands.inspect(context); }
        }
        void actor() { owner = "actor"; actorTasks.removeFirst().run(); }
        void target() { owner = "target"; targetTasks.removeFirst().run(); }
        void drain() { while (!actorTasks.isEmpty() || !targetTasks.isEmpty()) { if (!actorTasks.isEmpty()) actor(); else target(); } }
        void assertNoAction() { assertEquals(0, mutations); assertEquals(0, reads); }
        @Override public void close() { bukkit.close(); }
    }

    @ParameterizedTest @ValueSource(strings={"glow", "sudo", "inspect"})
    void remoteActionAndReplyStayOnTheirOwners(String command) {
        try (var f = new Fixture()) {
            f.request(command); f.assertNoAction(); f.actor(); f.assertNoAction(); f.target();
            verifyNoInteractions(f.messages); clearInvocations(f.target); f.actor();
            verifyNoInteractions(f.target);
            if (command.equals("inspect")) { assertEquals(1, f.reads); verify(f.messages).sendUnprefixed(eq(f.actor), eq("staff.inspect-title"), anyMap()); }
            else assertEquals(1, f.mutations);
        }
    }

    @ParameterizedTest @ValueSource(strings={"glow", "sudo", "inspect"})
    void revokedBeforeActorAuthorizationNeverRunsOnTarget(String command) {
        try (var f = new Fixture()) {
            f.request(command); f.permissions.put("essentialsdx.command." + command, false); f.drain();
            f.assertNoAction(); verify(f.messages).send(f.actor, "error.action-recheck");
        }
    }

    @ParameterizedTest @ValueSource(strings={"glow", "sudo", "inspect"})
    void reloadAfterAuthorizationRefusesStaleTargetTask(String command) {
        try (var f = new Fixture()) {
            f.request(command); f.actor(); f.revision++; f.target(); f.assertNoAction(); f.actor();
            verify(f.messages).send(f.actor, "error.action-recheck");
        }
    }

    @ParameterizedTest @ValueSource(strings={"glow", "sudo", "inspect"})
    void commandDisabledWhileQueuedCannotApply(String command) {
        try (var f = new Fixture()) {
            f.request(command); f.actor(); (command.equals("glow") ? f.nicknames : f.staff).set("commands." + command, false);
            f.target(); f.assertNoAction(); f.actor(); verify(f.messages).send(f.actor, "error.action-recheck");
        }
    }

    @ParameterizedTest @ValueSource(strings={"glow", "sudo", "inspect"})
    void targetRetirementDoesNotRunOrLeakAReply(String command) {
        try (var f = new Fixture()) {
            f.request(command); f.actor(); f.targetOnline = false; f.target(); f.assertNoAction(); verifyNoInteractions(f.messages);
        }
    }

    @Test void glowStillRequiresItsSeparateOthersNode() {
        try (var f = new Fixture()) {
            f.permissions.put("essentialsdx.command.glow.others", false); f.request("glow"); f.drain();
            f.assertNoAction(); verify(f.messages).send(f.actor, "error.action-recheck");
        }
    }

    @Test void explicitSelfGlowDoesNotRequireOthers() {
        try (var f = new Fixture()) {
            f.permissions.put("essentialsdx.command.glow.others", false);
            f.names.glow(new CommandContext(f.actor, "glow", new String[]{"Actor"}, f.messages)); f.drain();
            verify(f.actor).setGlowing(true); assertTrue(f.targetTasks.isEmpty());
        }
    }

    @Test void privateInspectionIsWithheldIfAccessIsRevokedBeforeReply() {
        try (var f = new Fixture()) {
            f.request("inspect"); f.actor(); f.target(); f.permissions.put("essentialsdx.command.inspect", false); f.actor();
            verify(f.messages, never()).sendUnprefixed(any(), anyString(), anyMap()); verify(f.messages).send(f.actor, "error.action-recheck");
        }
    }

    @Test void sudoDoesNotClaimSuccessWhenDownstreamCommandReturnsFalse() {
        try (var f = new Fixture()) {
            f.commandAccepted = false; f.request("sudo"); f.drain(); assertEquals(1, f.mutations);
            verify(f.messages).send(eq(f.actor), eq("staff.sudo-failed"), anyMap());
            verify(f.messages, never()).send(eq(f.actor), eq("staff.sudo-complete"), anyMap());
        }
    }

    @Test void inspectionUsesActualModifiedMaximumHealthOnTargetOwner() {
        try (var f = new Fixture()) {
            f.maximumHealth = 40;
            f.request("inspect"); f.drain();
            verify(f.messages).sendUnprefixed(f.actor, "staff.inspect-line", Map.of("label", "Health", "value", "17/40"));
        }
    }

    @Test void inspectionReportsVanillaMaximumHealthOnTargetOwner() {
        try (var f = new Fixture()) {
            f.request("inspect"); f.drain();
            verify(f.messages).sendUnprefixed(f.actor, "staff.inspect-line", Map.of("label", "Health", "value", "17/20"));
        }
    }

    @Test void regionalInspectionTreatsInvisibleTargetsAsUnavailable() {
        try (var f = new Fixture(true)) {
            when(f.actor.canSee(f.target)).thenReturn(false);
            f.request("inspect"); f.drain(); f.assertNoAction();
            verify(f.messages).send(f.actor, "error.player-not-found", Map.of("player", "Target"));
        }
    }

    @ParameterizedTest @ValueSource(booleans={true, false})
    void regionalInspectionDoesNotReadAfterEitherParticipantChangesSession(boolean targetChanged) {
        try (var f = new Fixture(true)) {
            f.request("inspect"); f.actor();
            f.authorities.put((targetChanged ? f.target : f.actor).getUniqueId(), new Object());
            f.target(); f.actor(); f.assertNoAction();
            verify(f.messages).send(f.actor, "error.action-recheck");
        }
    }

    @ParameterizedTest @ValueSource(booleans={true, false})
    void regionalInspectionDoesNotDeliverAfterEitherParticipantChangesSession(boolean targetChanged) {
        try (var f = new Fixture(true)) {
            f.request("inspect"); f.actor(); f.target();
            f.authorities.put((targetChanged ? f.target : f.actor).getUniqueId(), new Object());
            f.actor();
            assertEquals(1, f.reads);
            verify(f.messages, never()).sendUnprefixed(any(), anyString(), anyMap());
            verify(f.messages).send(f.actor, "error.action-recheck");
        }
    }
}
