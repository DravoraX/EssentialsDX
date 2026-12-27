package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.command.CommandRegistry;
import com.dravorax.essentialsdx.command.CommandRegistry.CommandAccess;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.integration.LuckPermsRanks;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.PunishmentPolicy;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

class RegionalSudoCommandsTest {
    private static final String SUDO = "essentialsdx.command.sudo";
    private static final String PING = "essentialsdx.command.ping";

    @Test void rejectsUnlistedCommandsForeignNamespacesAndAdministrationAliases() {
        try (var f = new Fixture()) {
            f.staffConfig.set("allowed-sudo-commands", List.of(
                    "other:ping", "essentialsdx:edx", "essentialsdx:essentialsdx", "essentialsdx:latency"));
            when(f.registry.access("essentialsdx:edx")).thenReturn(
                    Optional.of(new CommandAccess("edx", "essentialsdx.admin", null, true, true)));
            when(f.registry.access("essentialsdx:essentialsdx")).thenReturn(
                    Optional.of(new CommandAccess("edx", "essentialsdx.admin", null, true, true)));
            when(f.registry.access("essentialsdx:latency")).thenReturn(
                    Optional.of(new CommandAccess("ping", PING, Module.UTILITY, true, true)));

            for (String command : List.of("ping", "other:ping", "edx", "essentialsdx:essentialsdx", "latency")) {
                f.execute(command);
            }
            verify(f.messages, times(5)).send(f.actor, "staff.sudo-blocked");
            verifyNoInteractions(f.scheduler, f.logger);
            verify(f.target, never()).performCommand(anyString());
        }
    }

    @Test void checksActorPermissionAndRejectsAnEquallyRankedTarget() {
        try (var f = new Fixture()) {
            f.actorCanSudo = false;
            f.execute("ping");
            verify(f.messages).send(f.actor, "error.no-permission");
            assertTrue(f.targetTasks.isEmpty());

            f.actorCanSudo = true;
            f.targetOp = true;
            f.execute("ping");
            f.runTarget();
            f.runActor();

            verify(f.messages).send(f.actor, "staff.sudo-rank", Map.of());
            verify(f.target, never()).performCommand(anyString());
            verifyNoInteractions(f.logger);
        }
    }

    @Test void checksTargetAdmissionAndDelegatedCommandPermissionOnTargetOwner() {
        try (var f = new Fixture()) {
            f.execute("ping");
            f.targetAdmitted = false;
            f.runTarget();
            f.runActor();
            verify(f.messages).send(f.actor, "error.action-recheck", Map.of());

            f.targetAdmitted = true;
            f.targetCanPing = false;
            f.execute("ping");
            f.runTarget();
            f.runActor();
            verify(f.messages).send(f.actor, "staff.sudo-target-denied", Map.of());

            f.targetCanPing = true;
            f.execute("ping");
            when(f.registry.access("essentialsdx:ping")).thenReturn(
                    Optional.of(new CommandAccess("ping", PING, Module.UTILITY, false, true)));
            f.runTarget();
            f.runActor();
            verify(f.messages, times(2)).send(f.actor, "staff.sudo-target-denied", Map.of());
            verify(f.target, never()).performCommand(anyString());
            verifyNoInteractions(f.logger);
        }
    }

    @Test void normalCommandPolicyCanBlockDelegationOnTheTargetOwner() {
        try (var f = new Fixture()) {
            f.targetCommandAllowed = false;
            f.execute("ping", "argument");
            f.runTarget();
            f.runActor();

            assertEquals("/essentialsdx:ping argument", f.checkedCommand);
            verify(f.target, never()).performCommand(anyString());
            verifyNoInteractions(f.logger);
        }
    }

    @Test void dispatchesOnTargetOwnerAndRecordsOnlyCommandLabelAndIds() {
        try (var f = new Fixture()) {
            f.execute("/PING", "private-argument");
            verify(f.target, never()).performCommand(anyString());
            f.runTarget();
            verify(f.target).performCommand("essentialsdx:ping private-argument");
            verify(f.messages, never()).send(eq(f.actor), eq("staff.sudo-dispatched"), anyMap());
            f.runActor();
            verify(f.messages).send(f.actor, "staff.sudo-dispatched",
                    Map.of("player", "Target", "command", "essentialsdx:ping"));

            var audit = ArgumentCaptor.forClass(String.class);
            verify(f.logger, times(2)).info(audit.capture());
            assertTrue(audit.getAllValues().get(0).startsWith("Regional sudo DISPATCHING reference="));
            assertTrue(audit.getAllValues().get(1).startsWith("Regional sudo DISPATCHED reference="));
            for (String line : audit.getAllValues()) {
                assertTrue(line.contains("actor=" + f.actorId + " target=" + f.targetId + " command=essentialsdx:ping"));
                assertFalse(line.contains("private-argument"));
            }
        }
    }

    @Test void rejectsMissingTargetAuthorityAndInvalidatesPendingRequestsAfterAWorkerChange() {
        try (var f = new Fixture()) {
            f.targetStamp = null;
            f.execute("ping");
            verify(f.messages).send(f.actor, "error.player-not-found", Map.of("player", "Target"));
            assertTrue(f.targetTasks.isEmpty());

            f.targetStamp = new Object();
            f.execute("ping");
            f.targetStamp = new Object();
            f.runTarget();
            f.runActor();
            verify(f.messages).send(f.actor, "error.action-recheck", Map.of());

            f.execute("ping");
            f.actorStamp = new Object();
            f.runTarget();
            f.runActor();
            verify(f.messages, times(1)).send(f.actor, "error.action-recheck", Map.of());
            verify(f.target, never()).performCommand(anyString());
        }
    }

    @Test void failsClosedWhenTargetQueueExceedsTheApprovalWindowOrConfigChanges() {
        try (var f = new Fixture()) {
            f.execute("ping");
            f.clock.addAndGet(Duration.ofSeconds(2).toNanos());
            f.runTarget();
            f.runActor();

            f.execute("ping");
            f.revision.incrementAndGet();
            f.runTarget();
            f.runActor();

            verify(f.messages, times(2)).send(f.actor, "error.action-recheck", Map.of());
            verify(f.target, never()).performCommand(anyString());
            verifyNoInteractions(f.logger);
        }
    }

    @Test void rechecksActorPermissionAfterAsyncRankLookup() {
        try (var f = new Fixture(); var ranks = mockStatic(LuckPermsRanks.class)) {
            when(f.manager.isPluginEnabled("LuckPerms")).thenReturn(true);
            var loaded = new CompletableFuture<Predicate<String>>();
            ranks.when(() -> LuckPermsRanks.load(f.targetId)).thenReturn(loaded);

            f.execute("ping");
            assertTrue(f.targetTasks.isEmpty());
            loaded.complete(node -> false);
            f.actorCanSudo = false;
            f.runActor();
            f.runActor();

            assertTrue(f.targetTasks.isEmpty());
            verify(f.target, never()).performCommand(anyString());
            verifyNoInteractions(f.logger);
        }
    }

    @Test void allowedServerConsoleGetsOneDispatchReplyOnGlobalOwner() {
        try (var f = new Fixture()) {
            var console = mock(ConsoleCommandSender.class);
            when(console.hasPermission(SUDO)).thenAnswer(call -> {
                assertEquals("global", f.owner);
                return true;
            });
            f.execute(console, "ping");
            f.runTarget();
            f.owner = "global";
            f.globalTasks.removeFirst().run();

            verify(f.messages, never()).send(console, "error.players-only");
            verify(f.messages).send(console, "staff.sudo-dispatched",
                    Map.of("player", "Target", "command", "essentialsdx:ping"));
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final MessageService messages = mock(MessageService.class);
        final CommandRegistry registry = mock(CommandRegistry.class);
        final Logger logger = mock(Logger.class);
        final PluginManager manager = mock(PluginManager.class);
        final Player actor = mock(Player.class);
        final Player target = mock(Player.class);
        final UUID actorId = UUID.randomUUID();
        final UUID targetId = UUID.randomUUID();
        final YamlConfiguration staffConfig = new YamlConfiguration();
        final YamlConfiguration policy = new YamlConfiguration();
        final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        final ArrayDeque<Runnable> actorTasks = new ArrayDeque<>();
        final ArrayDeque<Runnable> targetTasks = new ArrayDeque<>();
        final ArrayDeque<Runnable> globalTasks = new ArrayDeque<>();
        final AtomicLong clock = new AtomicLong();
        final AtomicLong revision = new AtomicLong();
        final RegionalSudoCommands commands = new RegionalSudoCommands(
                configs, scheduler, messages, registry, this::authority, this::admitted,
                this::commandAllowed, clock::get, logger);
        String owner = "actor";
        Object actorStamp = new Object();
        Object targetStamp = new Object();
        boolean actorCanSudo = true;
        boolean targetOp;
        boolean targetCanPing = true;
        boolean targetAdmitted = true;
        boolean targetCommandAllowed = true;
        String checkedCommand;

        Fixture() {
            when(configs.file("modules/staff/config.yml")).thenReturn(staffConfig);
            when(configs.file(PunishmentPolicy.FILE)).thenReturn(policy);
            when(configs.revision()).thenAnswer(call -> revision.get());
            when(registry.access("essentialsdx:ping")).thenReturn(
                    Optional.of(new CommandAccess("ping", PING, Module.UTILITY, true, true)));
            when(actor.getUniqueId()).thenReturn(actorId);
            when(target.getUniqueId()).thenReturn(targetId);
            when(target.getName()).thenReturn("Target");
            bukkit.when(() -> Bukkit.getPlayerExact("Target")).thenReturn(target);
            bukkit.when(Bukkit::getPluginManager).thenReturn(manager);
            when(actor.canSee(target)).thenAnswer(call -> {
                assertEquals("actor", owner);
                return true;
            });
            when(actor.isOp()).thenAnswer(call -> {
                assertEquals("actor", owner);
                return true;
            });
            when(actor.hasPermission(SUDO)).thenAnswer(call -> {
                assertEquals("actor", owner);
                return actorCanSudo;
            });
            when(target.isOnline()).thenAnswer(call -> {
                assertEquals("target", owner);
                return true;
            });
            when(target.isOp()).thenAnswer(call -> {
                assertEquals("target", owner);
                return targetOp;
            });
            when(target.hasPermission(PING)).thenAnswer(call -> {
                assertEquals("target", owner);
                return targetCanPing;
            });
            when(target.performCommand(anyString())).thenAnswer(call -> {
                assertEquals("target", owner);
                return true;
            });

            doAnswer(call -> {
                actorTasks.add(call.getArgument(1));
                return null;
            }).when(scheduler).runEntity(eq(actor), any(), any());
            doAnswer(call -> {
                targetTasks.add(call.getArgument(1));
                return null;
            }).when(scheduler).runEntity(eq(target), any(), any());
            doAnswer(call -> {
                globalTasks.add(call.getArgument(0));
                return null;
            }).when(scheduler).runGlobal(any(), any());
        }

        Object authority(UUID id) { return actorId.equals(id) ? actorStamp : targetStamp; }

        boolean admitted(Player player) {
            if (player == actor) {
                assertEquals("actor", owner);
                return true;
            }
            assertSame(target, player);
            assertEquals("target", owner);
            return targetAdmitted;
        }

        boolean commandAllowed(Player player, String command) {
            assertSame(target, player);
            assertEquals("target", owner);
            checkedCommand = command;
            return targetCommandAllowed;
        }

        void execute(String... input) { execute(actor, input); }

        void execute(CommandSender sender, String... input) {
            owner = sender == actor ? "actor" : "global";
            String[] args = new String[input.length + 1];
            args[0] = "Target";
            System.arraycopy(input, 0, args, 1, input.length);
            assertTrue(commands.execute(new CommandContext(sender, "sudo", args, messages)));
        }

        void runActor() { owner = "actor"; actorTasks.removeFirst().run(); }
        void runTarget() { owner = "target"; targetTasks.removeFirst().run(); }

        @Override public void close() {
            commands.close();
            bukkit.close();
        }
    }
}
