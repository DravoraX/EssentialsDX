package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class RegionalMaintenanceCommandsTest {
    @Test void permissionAndModuleSwitchesBlockAllPolicyAccess() {
        try (var fixture = new Fixture()) {
            when(fixture.player.hasPermission(RegionalMaintenanceCommands.PERMISSION)).thenReturn(false);
            fixture.run("on");
            fixture.run("list");
            when(fixture.player.hasPermission(RegionalMaintenanceCommands.PERMISSION)).thenReturn(true);
            fixture.config.set("enabled", false);
            fixture.run("on");
            fixture.config.set("enabled", true);
            fixture.config.set("commands.maintenance", false);
            fixture.run("off");
            var block = mock(BlockCommandSender.class);
            fixture.config.set("commands.maintenance", true);
            when(block.hasPermission(anyString())).thenReturn(true);
            fixture.commands.execute(fixture.context(block, "on"));
            verifyNoInteractions(fixture.backend);
        }
    }

    @Test void exactIgnOrUuidIsCanonicalizedWithoutAnOnlineTargetLookup() {
        try (var fixture = new Fixture()) {
            when(fixture.backend.editAllowlist(any(), any(), anyString(), anyBoolean(), any())).thenAnswer(call ->
                    CompletableFuture.completedFuture(fixture.change(call.getArgument(1), true)));
            fixture.run("allow", ".FirstJoin-Name");
            fixture.runOwner();
            verify(fixture.backend).editAllowlist(any(), any(), eq(".firstjoin-name"), eq(true), any());

            UUID id = UUID.randomUUID();
            fixture.run("remove", id.toString().toUpperCase(java.util.Locale.ROOT));
            fixture.runOwner();
            verify(fixture.backend).editAllowlist(any(), any(), eq(id.toString()), eq(false), any());

            fixture.run("allow", "invalid /name");
            fixture.run("remove", "abc", "extra");
            verify(fixture.backend, times(2)).editAllowlist(any(), any(), anyString(), anyBoolean(), any());
        }
    }

    @Test void enablingPassesActorIdentityAndTheEffectiveFileAllowlistToTheAtomicWrite() {
        try (var fixture = new Fixture()) {
            fixture.config.set("allowed-names", List.of("OwNeR"));
            var source = new CompletableFuture<RegionalMaintenanceStore.Change>();
            when(fixture.backend.setMode(any(), any(), eq(true), anyString(), anyBoolean(), any())).thenReturn(source);
            fixture.run("on", "World", "updates");

            var actor = ArgumentCaptor.forClass(RegionalMaintenanceCommands.Actor.class);
            verify(fixture.backend).setMode(actor.capture(), any(), eq(true), eq("World updates"), eq(true), any());
            assertEquals(fixture.id, actor.getValue().id());
            assertEquals("Owner", actor.getValue().ign());
            assertSame(fixture.session.get(), actor.getValue().session());
            verifyNoInteractions(fixture.messages);

            source.completeExceptionally(new ModerationDeniedException("Allow yourself first with /maintenance allow <IGN>."));
            fixture.runOwner();
            verify(fixture.messages).sendRaw(eq(fixture.player), anyString(),
                    eq(Map.of("message", "Allow yourself first with /maintenance allow <IGN>.")));
        }
    }

    @Test void ownershipGenerationConfigRevisionAndShortPermissionSampleFenceQueuedWrites() {
        try (var fixture = new Fixture()) {
            when(fixture.backend.setMode(any(), any(), anyBoolean(), anyString(), anyBoolean(), any()))
                    .thenReturn(new CompletableFuture<>());
            fixture.run("off");
            var guard = ArgumentCaptor.forClass(BooleanSupplier.class);
            verify(fixture.backend).setMode(any(), any(), eq(false), eq("Server maintenance"), eq(false), guard.capture());
            var permit = guard.getValue();
            // This is the SQL-thread contract. Verify the guard never samples Bukkit.
            clearInvocations(fixture.player, fixture.backend);
            assertTrue(permit.getAsBoolean());
            verifyNoInteractions(fixture.player);
            verify(fixture.backend, never()).owns(any());

            fixture.clock.addAndGet(TimeUnit.SECONDS.toNanos(1));
            assertFalse(permit.getAsBoolean());
            fixture.clock.set(0);
            fixture.revision.incrementAndGet();
            assertFalse(permit.getAsBoolean());
            fixture.revision.decrementAndGet();
            Object previousSession = fixture.session.getAndSet(new Object());
            assertFalse(permit.getAsBoolean());
            fixture.session.set(previousSession);
            fixture.commands.retire(fixture.id);
            assertFalse(permit.getAsBoolean());
        }
    }

    @Test void queuedFeedbackIsHiddenAfterRevocationAndTheOwnerCanRunNewCommandsAfterRegrant() {
        try (var fixture = new Fixture()) {
            var source = new CompletableFuture<RegionalMaintenanceStore.State>();
            when(fixture.backend.status(any(), any())).thenReturn(source);
            fixture.run();
            source.complete(new RegionalMaintenanceStore.State(true, "Upgrade", 3));
            when(fixture.player.hasPermission(RegionalMaintenanceCommands.PERMISSION)).thenReturn(false);
            fixture.runOwner();
            verifyNoInteractions(fixture.messages);

            when(fixture.player.hasPermission(RegionalMaintenanceCommands.PERMISSION)).thenReturn(true);
            fixture.run("status");
            fixture.runOwner();
            verify(fixture.backend, times(2)).status(any(), any());
            verify(fixture.messages).sendRaw(eq(fixture.player), anyString(),
                    eq(Map.of("state", "ON", "reason", "Upgrade")));
        }
    }

    @Test void consoleReadsAndWritesUseTheGlobalSchedulerWithoutSamplingAPlayerLease() {
        try (var fixture = new Fixture()) {
            var console = mock(ConsoleCommandSender.class);
            when(console.hasPermission(RegionalMaintenanceCommands.PERMISSION)).thenReturn(true);
            when(console.getName()).thenReturn("CONSOLE");
            when(fixture.backend.setMode(any(), any(), anyBoolean(), anyString(), anyBoolean(), any())).thenAnswer(call ->
                    CompletableFuture.completedFuture(fixture.change(call.getArgument(1), true)));
            fixture.commands.execute(fixture.context(console, "on", "Console request"));

            var actor = ArgumentCaptor.forClass(RegionalMaintenanceCommands.Actor.class);
            verify(fixture.backend).setMode(actor.capture(), any(), eq(true), eq("Console request"), eq(false), any());
            assertEquals(new UUID(0, 0), actor.getValue().id());
            assertNull(actor.getValue().ign());
            assertNull(actor.getValue().session());
            verify(fixture.backend, never()).session(any());
            verify(fixture.backend, never()).owns(any());
            verify(fixture.scheduler).runGlobal(any(), any());
            verify(fixture.messages, never()).sendRaw(eq(console), anyString(), anyMap());
            fixture.runOwner();
            verify(fixture.messages).sendRaw(eq(console), anyString(), argThat(values -> "ON".equals(values.get("mode"))));
        }
    }

    @Test void configuredUuidsAndNamesAreParsedCaseInsensitively() {
        UUID allowed = UUID.randomUUID();
        var config = new YamlConfiguration();
        config.set("allowed-uuids", List.of(allowed.toString().toUpperCase(java.util.Locale.ROOT), "1-2-3-4-5"));
        config.set("allowed-names", List.of("MixedCase", "other name"));
        var configured = RegionalMaintenanceCommands.configuredAllows(config);
        assertEquals(1, configured.uuids().size());
        assertEquals(1, configured.names().size());
        assertTrue(configured.contains(allowed, null));
        assertTrue(configured.contains(UUID.randomUUID(), "MIXEDCASE"));
        assertFalse(configured.contains(UUID.randomUUID(), "other name"));
    }

    private static final class Fixture implements AutoCloseable {
        final YamlConfiguration config = new YamlConfiguration();
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final MessageService messages = mock(MessageService.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final RegionalMaintenanceCommands.Backend backend = mock(RegionalMaintenanceCommands.Backend.class);
        final Player player = mock(Player.class);
        final UUID id = UUID.randomUUID();
        final AtomicLong revision = new AtomicLong(1), clock = new AtomicLong();
        final AtomicReference<Object> session = new AtomicReference<>(new Object());
        final ArrayDeque<Runnable> owner = new ArrayDeque<>();
        final RegionalMaintenanceCommands commands = new RegionalMaintenanceCommands(configs, messages, scheduler, backend, clock::get);

        Fixture() {
            when(configs.file(RegionalMaintenanceCommands.FILE)).thenReturn(config);
            when(configs.revision()).thenAnswer(call -> revision.get());
            when(player.getUniqueId()).thenReturn(id);
            when(player.getName()).thenReturn("Owner");
            when(player.isOnline()).thenReturn(true);
            when(player.hasPermission(RegionalMaintenanceCommands.PERMISSION)).thenReturn(true);
            when(backend.session(id)).thenAnswer(call -> session.get());
            when(backend.owns(id)).thenReturn(true);
            doAnswer(call -> { owner.add(call.getArgument(1)); return null; }).when(scheduler).runEntity(eq(player), any(), any());
            doAnswer(call -> { owner.add(call.getArgument(0)); return null; }).when(scheduler).runGlobal(any(), any());
        }

        RegionalMaintenanceStore.Change change(UUID operation, boolean changed) {
            return new RegionalMaintenanceStore.Change(operation, new RegionalMaintenanceStore.State(true, "Upgrade", 3), changed);
        }

        void run(String... args) { assertTrue(commands.execute(context(player, args))); }
        void runOwner() { owner.removeFirst().run(); }
        CommandContext context(CommandSender sender, String... args) { return new CommandContext(sender, "maintenance", args, messages); }
        @Override public void close() { commands.close(); }
    }
}

