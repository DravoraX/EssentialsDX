package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.CaseRecord;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class RegionalCaseCommandsTest {
    @Test void ownershipAndReportPermissionAreCheckedAgainAfterResolvingTheSubject() {
        try (var f = new Fixture()) {
            var target = new CompletableFuture<UUID>();
            when(f.backend.resolveTarget(any(), anyString())).thenReturn(target);
            f.commands.report(f.context("report", "Subject", "Possible combat cheating"));
            when(f.player.hasPermission("essentialsdx.command.report")).thenReturn(false);
            target.complete(f.subject);
            verify(f.backend, never()).report(any(), any(), anyInt(), anyLong(), any());

            when(f.player.hasPermission("essentialsdx.command.report")).thenReturn(true);
            var moved = new CompletableFuture<UUID>();
            when(f.backend.resolveTarget(any(), anyString())).thenReturn(moved);
            f.commands.report(f.context("report", "Subject", "Possible combat cheating"));
            f.session.set(new Object());
            moved.complete(f.subject);
            verify(f.backend, never()).report(any(), any(), anyInt(), anyLong(), any());
        }
    }

    @Test void editSubmitsOnlyTheReadRevisionAndItsWritePermitExpires() {
        try (var f = new Fixture()) {
            var stored = new CompletableFuture<CaseRecord>();
            when(f.backend.get(any(), eq(f.record.id()), any())).thenReturn(CompletableFuture.completedFuture(Optional.of(f.record)));
            var guard = new AtomicReference<BooleanSupplier>();
            when(f.backend.edit(any(), eq(f.record.id()), eq(7), eq("NOTE"), eq("Reviewed carefully"), any()))
                    .thenAnswer(call -> {
                        guard.set(call.getArgument(5));
                        return stored;
                    });
            f.commands.cases(f.context("cases", "note", f.record.id().toString(), "Reviewed carefully"));
            assertNotNull(guard.get());
            assertTrue(guard.get().getAsBoolean());
            f.clock.addAndGet(TimeUnit.SECONDS.toNanos(1));
            assertFalse(guard.get().getAsBoolean());
            stored.complete(f.record);
            verify(f.backend).edit(any(), eq(f.record.id()), eq(7), eq("NOTE"), eq("Reviewed carefully"), any());
        }
    }

    @Test void casesManageIsSeparateAndAutomatedSendersCannotReadPrivateCases() {
        try (var f = new Fixture()) {
            when(f.player.hasPermission("essentialsdx.cases.manage")).thenReturn(false);
            f.commands.cases(f.context("cases", "close", f.record.id().toString(), "Reviewed carefully"));
            var block = mock(BlockCommandSender.class);
            when(block.hasPermission(anyString())).thenReturn(true);
            f.commands.cases(new CommandContext(block, "cases", new String[]{"list"}, f.messages));
            verifyNoInteractions(f.backend);

            f.commands.cases(f.context("reports"));
            verify(f.menu).open(f.player, "OPEN", 0);
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final MessageService messages = mock(MessageService.class);
        final RegionalCaseCommands.Backend backend = mock(RegionalCaseCommands.Backend.class);
        final RegionalCaseCommands.Menu menu = mock(RegionalCaseCommands.Menu.class);
        final Player player = mock(Player.class);
        final AtomicLong clock = new AtomicLong();
        final AtomicReference<Object> session = new AtomicReference<>(new Object());
        final UUID actor = UUID.randomUUID(), subject = UUID.randomUUID();
        final CaseRecord record = new CaseRecord(UUID.randomUUID(), subject, actor, "Reporter", "Potential cheating",
                "OPEN", "", "", "", 1, 1, 7);
        final RegionalCaseCommands commands = new RegionalCaseCommands(configs, messages, scheduler, backend, menu, clock::get);

        Fixture() {
            when(configs.file(anyString())).thenReturn(new YamlConfiguration());
            when(menu.enabled()).thenReturn(true);
            when(player.getUniqueId()).thenReturn(actor);
            when(player.getName()).thenReturn("Reporter");
            when(player.hasPermission(anyString())).thenReturn(true);
            when(backend.session(actor)).thenAnswer(call -> session.get());
            when(backend.owns(actor)).thenReturn(true);
            doAnswer(call -> {
                call.<Runnable>getArgument(1).run();
                return null;
            }).when(scheduler).runEntity(eq(player), any(), any());
        }

        CommandContext context(String label, String... args) { return new CommandContext(player, label, args, messages); }
        @Override public void close() { commands.close(); }
    }
}

