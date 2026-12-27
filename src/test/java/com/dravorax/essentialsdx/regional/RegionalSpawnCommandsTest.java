package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class RegionalSpawnCommandsTest {
    @Test void ambiguousDestinationAndUnauthorizedTargetDoNotPrepareAnyEdit() {
        try (var f = new Fixture(true)) {
            f.edit(false);
            f.edit(false, "privileged");
            f.edit(false, "other-worker");
            verifyNoInteractions(f.backend);
        }
    }

    @Test void firstSpawnSelectsOnlyAnAccessibleDestination() {
        try (var f = new Fixture(false)) {
            f.first("eu");
            verify(f.backend).firstSpawn(f.player, f.destination);
            f.first("privileged");
            verifyNoMoreInteractions(f.backend);
        }
    }

    @Test void confirmationIsOneUseAndKeepsTheExactReviewedOperation() {
        try (var f = new Fixture(false)) {
            f.preview(false, true);
            f.edit(false, "eu", "confirm", f.token);
            assertNotNull(f.guard);
            assertTrue(f.guard.getAsBoolean());
            f.edit(false, "eu", "confirm", f.token);
            verify(f.backend).save(eq(f.player), same(f.proposal), any());
            f.saved.complete(true);
            f.runOwner();
            verify(f.messages).send(f.player, "spawn.set");
        }
    }

    @Test void typeChangeAndExpiredReviewCannotBeSaved() {
        try (var f = new Fixture(false)) {
            f.preview(true, false);
            f.edit(false, "eu", "confirm", f.token);
            verify(f.backend, never()).save(any(), any(), any());
            f.clock.addAndGet(TimeUnit.SECONDS.toNanos(60));
            f.edit(true, "eu", "confirm", f.token);
            verify(f.backend, never()).save(any(), any(), any());
        }
    }

    @Test void asynchronousSaveLosesItsOwnerGuardOnPermissionChangeOrRetirement() {
        try (var f = new Fixture(false)) {
            f.preview(true, false);
            f.edit(true, "eu", "confirm", f.token);
            assertTrue(f.guard.getAsBoolean());
            when(f.player.hasPermission("essentialsdx.command.setfirstspawn")).thenReturn(false);
            assertFalse(f.guard.getAsBoolean());
            when(f.player.hasPermission("essentialsdx.command.setfirstspawn")).thenReturn(true);
            f.commands.retire(f.actor);
            assertFalse(f.guard.getAsBoolean());
            f.saved.complete(false);
            assertTrue(f.owner.isEmpty());
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final MessageService messages = mock(MessageService.class);
        final RegionalSpawnCommands.Backend backend = mock(RegionalSpawnCommands.Backend.class);
        final Player player = mock(Player.class);
        final World world = mock(World.class);
        final UUID actor = UUID.randomUUID();
        final AtomicLong clock = new AtomicLong();
        final ArrayDeque<Runnable> owner = new ArrayDeque<>();
        final CompletableFuture<Boolean> saved = new CompletableFuture<>();
        final RegionalSettings.Point point = new RegionalSettings.Point("overworld", 2.5, 64, 2.5, 0, 0);
        final RegionalSettings.Destination destination = destination("eu", "eu", "");
        final FencedPlayerWrite lease = new FencedPlayerWrite(UUID.randomUUID(), "eu-1", "eu", 1, 3);
        final RegionalSpawnCommands commands;
        RegionalSpawnCommands.Edit proposal;
        BooleanSupplier guard;
        String token;

        Fixture(boolean ambiguous) {
            when(configs.file("modules/spawn/config.yml")).thenReturn(new YamlConfiguration());
            var regionalModule = new YamlConfiguration();
            regionalModule.set("enabled", true);
            when(configs.file(RegionalSettings.FILE)).thenReturn(regionalModule);
            when(player.getUniqueId()).thenReturn(actor);
            when(player.getEntityId()).thenReturn(42);
            when(player.isOnline()).thenReturn(true);
            when(player.getWorld()).thenReturn(world);
            when(world.getName()).thenReturn("world");
            when(player.hasPermission(startsWith("essentialsdx.command."))).thenReturn(true);
            var destinations = new java.util.LinkedHashMap<>(Map.of("eu", destination,
                    "privileged", destination("privileged", "eu", "other.staff"),
                    "other-worker", destination("other-worker", "za", "")));
            if (ambiguous) destinations.put("second", destination("second", "eu", ""));
            var settings = new RegionalSettings(true, "eu-1", Set.of("eu"), Map.of("overworld", "world"),
                    Map.copyOf(destinations), 8, 30, 0, 0, "TITLE", false, false);
            doAnswer(call -> {
                owner.add(call.getArgument(1));
                return null;
            }).when(scheduler).runEntity(eq(player), any(), any());
            when(backend.save(eq(player), any(), any())).thenAnswer(call -> {
                guard = call.getArgument(2);
                return saved;
            });
            doAnswer(call -> {
                String confirm = String.valueOf(call.<Map<?, ?>>getArgument(2).get("command"));
                token = confirm.substring(confirm.lastIndexOf(' ') + 1);
                return null;
            }).when(messages).sendRaw(eq(player), contains("Rᴇᴠɪᴇᴡ"), anyMap());
            commands = new RegionalSpawnCommands(configs, scheduler, messages, settings, backend, clock::get);
        }

        private RegionalSettings.Destination destination(String key, String region, String permission) {
            return new RegionalSettings.Destination(key, region, key, "COMPASS", permission,
                    point, "overworld", -10, 10, -10, 10, 32, 128, true);
        }

        void preview(boolean first, boolean implicit) {
            proposal = new RegionalSpawnCommands.Edit(destination, first, point, lease, 0, UUID.randomUUID(), 1);
            when(backend.prepare(player, destination, first)).thenReturn(CompletableFuture.completedFuture(Optional.of(proposal)));
            if (implicit) edit(first);
            else edit(first, "eu");
            runOwner();
            UUID.fromString(token);
        }

        void runOwner() { owner.remove().run(); }

        void edit(boolean first, String... args) {
            commands.edit(new CommandContext(player, first ? "setfirstspawn" : "setspawn", args, messages), first);
        }

        void first(String... args) {
            commands.firstSpawn(new CommandContext(player, "firstspawn", args, messages));
        }

        @Override public void close() { commands.close(); }
    }
}
