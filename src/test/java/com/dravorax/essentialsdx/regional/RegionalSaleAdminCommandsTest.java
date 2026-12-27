package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;

class RegionalSaleAdminCommandsTest {
    @Test void unrelatedRoutesAndUnauthorizedCommandsNeverReadStorage() {
        var f = new Fixture();
        assertFalse(f.admin.execute(f.context(f.player, "doctor")));
        when(f.player.hasPermission("essentialsdx.admin.storage")).thenReturn(false);
        assertTrue(f.admin.execute(f.context(f.player, "storage", "pending")));
        verifyNoInteractions(f.store);
        assertTrue(f.async.isEmpty());
        verify(f.messages).send(f.player, "error.no-permission");
    }

    @Test void pendingQueryRunsOffThreadAndResponseReturnsToOwnersThread() {
        var f = new Fixture();
        f.admin.execute(f.context(f.player, "storage", "pending", "2"));
        verifyNoInteractions(f.store);
        assertEquals(1, f.async.size());
        f.async.remove().run();
        verify(f.store).pendingPage(2, 20);
        assertTrue(f.values.isEmpty());
        f.owner.remove().run();
        assertTrue(f.values.stream().anyMatch(values -> String.valueOf(values.get("value")).contains("2 /")));
    }

    @Test void permissionRevokedAfterReadDiscardsPrivateResponse() {
        var f = new Fixture();
        f.admin.execute(f.context(f.player, "storage", "transaction", f.sale.id().toString()));
        f.async.remove().run();
        when(f.player.hasPermission("essentialsdx.admin.storage")).thenReturn(false);
        f.owner.remove().run();
        assertTrue(f.values.isEmpty());
    }

    @Test void changedWorkerSessionDiscardsPrivateResponse() {
        var f = new Fixture();
        f.admin.execute(f.context(f.player, "storage", "transaction", f.sale.id().toString()));
        f.async.remove().run();
        f.authority.set(new Object());
        f.owner.remove().run();
        assertTrue(f.values.isEmpty());
    }

    @Test void oneReadPerActorRemainsAdmittedUntilResponseIsDelivered() {
        var f = new Fixture();
        f.admin.execute(f.context(f.player, "storage", "pending"));
        f.async.remove().run();
        f.admin.execute(f.context(f.player, "storage", "pending"));
        assertTrue(f.async.isEmpty());
        f.owner.remove().run();
        f.admin.execute(f.context(f.player, "storage", "pending"));
        assertEquals(1, f.async.size());
    }

    @Test void boundedPageAndCanonicalUuidValidationHappenBeforeStorage() {
        var f = new Fixture();
        for (String page : List.of("0", "-1", "10002", "2147483648", "2.5"))
            f.admin.execute(f.context(f.player, "storage", "pending", page));
        f.admin.execute(f.context(f.player, "storage", "transaction", "1-1-1-1-1"));
        f.admin.execute(f.context(f.player, "storage", "audit", "invalid"));
        verifyNoInteractions(f.store);
        assertTrue(f.async.isEmpty());
    }

    @Test void rejectedReadsReleaseTheActorAdmission() {
        var f = new Fixture();
        doAnswer(call -> { ((Runnable) call.getArgument(1)).run(); return null; })
                .when(f.scheduler).runAsync(any(Runnable.class), any(Runnable.class));
        f.admin.execute(f.context(f.player, "storage", "pending"));
        f.admin.execute(f.context(f.player, "storage", "pending"));
        assertTrue(f.values.isEmpty());
        verifyNoInteractions(f.store);
    }

    @Test void shutdownDropsQueuedReadAndReply() {
        var f = new Fixture();
        f.admin.execute(f.context(f.player, "storage", "pending"));
        f.admin.close();
        f.async.remove().run();
        verifyNoInteractions(f.store);
        assertTrue(f.owner.isEmpty());
        assertTrue(f.values.isEmpty());
    }

    @Test void cancellationIsNotAvailableToPlayersOrRemoteConsole() {
        var f = new Fixture();
        RemoteConsoleCommandSender remote = mock(RemoteConsoleCommandSender.class);
        when(remote.hasPermission(anyString())).thenReturn(true);
        f.admin.execute(f.context(f.player, "storage", "cancel", f.sale.id().toString(), "Investigated item loss"));
        f.admin.execute(f.context(remote, "storage", "cancel", f.sale.id().toString(), "Investigated item loss"));
        verifyNoInteractions(f.store);
        assertFalse(f.admin.suggestions(f.context(f.player, "storage", "")).contains("cancel"));
        assertTrue(f.admin.suggestions(f.context(f.console, "storage", "")).contains("cancel"));
    }

    @Test void cancellationRequiresExtraPermissionAndClearReason() {
        var f = new Fixture();
        when(f.console.hasPermission("essentialsdx.admin.storage.cancel")).thenReturn(false);
        f.preview();
        when(f.console.hasPermission("essentialsdx.admin.storage.cancel")).thenReturn(true);
        f.admin.execute(f.context(f.console, "storage", "cancel", f.sale.id().toString(), "short"));
        f.admin.execute(f.context(f.console, "storage", "cancel", f.sale.id().toString(), "bad\nreason"));
        f.admin.execute(f.context(f.console, "storage", "cancel", f.sale.id().toString(), "x".repeat(241)));
        verifyNoInteractions(f.store);
    }

    @Test void cancellationPreviewIsReadOnlyAndConfirmPassesExactSnapshotAndReasonOnSharedWriteQueue() {
        var f = new Fixture();
        f.offerReview();
        verify(f.store, never()).cancelReviewed(any(), any(), anyString(), anyString(), any());
        UUID token = f.token.get();
        assertNotNull(token);
        f.confirm(token);
        verify(f.store, never()).cancelReviewed(any(), any(), anyString(), anyString(), any());
        assertEquals(1, f.queuedWrites.size());
        f.queuedWrites.remove().run();
        verify(f.writes).submit(eq(f.sale.player()), any());
        verify(f.store).cancelReviewed(eq(f.sale), eq(new UUID(0, 0)), eq("CONSOLE"),
                eq("Investigated item loss"), any(BooleanSupplier.class));
        f.owner.remove().run();
        f.confirm(token);
        assertTrue(f.queuedWrites.isEmpty());
    }

    @Test void cancellationTokenExpiresAndCannotConfirmAChangedSaleId() {
        var f = new Fixture();
        f.offerReview();
        UUID token = f.token.get();
        f.clock.addAndGet(TimeUnit.SECONDS.toNanos(61));
        f.confirm(token);
        assertTrue(f.queuedWrites.isEmpty());
        f.offerReview();
        f.admin.execute(f.context(f.console, "storage", "cancel", UUID.randomUUID().toString(), "confirm", f.token.get().toString()));
        assertTrue(f.queuedWrites.isEmpty());
        verify(f.store, never()).cancelReviewed(any(), any(), anyString(), anyString(), any());
    }

    @Test void staleDatabaseSnapshotDoesNotClaimSuccessfulAuditedCancellation() {
        var f = new Fixture();
        f.offerReview();
        when(f.store.cancelReviewed(any(), any(), anyString(), anyString(), any(BooleanSupplier.class))).thenReturn(false);
        f.confirm(f.token.get());
        f.queuedWrites.remove().run();
        f.owner.remove().run();
        assertTrue(f.values.stream().anyMatch(values -> "No cancellation applied".equals(values.get("label"))));
        assertFalse(f.values.stream().anyMatch(values -> "Cᴀɴᴄᴇʟʟᴀᴛɪᴏɴ ᴀᴜᴅɪᴛᴇᴅ".equals(values.get("title"))));
    }

    @Test void rejoiningPlayerOrStaleAuthorizationRejectsQueuedCancellation() {
        var f = new Fixture();
        f.offerReview();
        f.confirm(f.token.get());
        f.offline.set(false);
        f.queuedWrites.remove().run();
        f.owner.remove().run();
        verify(f.store, never()).cancelReviewed(any(), any(), anyString(), anyString(), any());
        f.offline.set(true);
        f.offerReview();
        f.confirm(f.token.get());
        f.clock.addAndGet(TimeUnit.SECONDS.toNanos(2));
        f.queuedWrites.remove().run();
        verify(f.store, never()).cancelReviewed(any(), any(), anyString(), anyString(), any());
    }

    @Test void remoteWorkerPreviewNamesTheOriginAndOffersNoToken() {
        var f = new Fixture();
        when(f.store.isOriginWorker(f.sale)).thenReturn(false);
        f.offerReview();
        assertEquals(null, f.token.get());
        assertTrue(f.values.stream().anyMatch(values -> ("Review this cancellation on the origin worker "
                + f.sale.worker() + '.').equals(values.get("detail"))));
        assertTrue(f.queuedWrites.isEmpty());
        verify(f.store, never()).cancelReviewed(any(), any(), anyString(), anyString(), any());
    }

    @Test void checkpointedOrCompletedSalesNeverOfferCancellation() {
        var f = new Fixture();
        for (String state : List.of("PREPARED", "ITEMS_SAVED", "COMPLETE", "CANCELLED")) {
            var changed = new RegionalSaleStore.Review(f.sale.id(), f.sale.player(), f.sale.playerName(), f.sale.amount(),
                    state, f.sale.worker(), f.sale.session(), f.sale.token(), f.sale.createdAt());
            when(f.store.review(f.sale.id())).thenReturn(Optional.of(changed));
            f.preview();
            f.async.remove().run();
            f.owner.remove().run();
            assertEquals(null, f.token.get());
        }
        verify(f.store, never()).cancelReviewed(any(), any(), anyString(), anyString(), any());
    }

    @Test void auditUsesPlainPlaceholdersAndDoesNotExposeRawSqlOrItems() {
        var f = new Fixture();
        String reason = "<click:run_command:'/op Bad'>untrusted note</click>";
        when(f.store.recoveryAudits(f.sale.id(), 20)).thenReturn(List.of(new RegionalSaleStore.ReviewAudit(
                UUID.randomUUID(), f.sale.id(), new UUID(0, 0), "CONSOLE", reason, 1_000)));
        f.admin.execute(f.context(f.player, "storage", "audit", f.sale.id().toString()));
        f.async.remove().run();
        f.owner.remove().run();
        assertTrue(f.values.stream().anyMatch(values -> reason.equals(values.get("value"))));
        assertFalse(f.templates.stream().anyMatch(template -> template.contains(reason)));
    }

    private static final class Fixture {
        final JavaPlugin plugin = mock(JavaPlugin.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final MessageService messages = mock(MessageService.class);
        final RegionalSaleStore store = mock(RegionalSaleStore.class);
        final PlayerWriteQueue writes = mock(PlayerWriteQueue.class);
        final Player player = mock(Player.class);
        final ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        final AtomicReference<Object> authority = new AtomicReference<>(new Object());
        final AtomicReference<UUID> token = new AtomicReference<>();
        final AtomicBoolean offline = new AtomicBoolean(true);
        final AtomicLong clock = new AtomicLong();
        final Queue<Runnable> async = new ArrayDeque<>();
        final Queue<Runnable> owner = new ArrayDeque<>();
        final Queue<Runnable> queuedWrites = new ArrayDeque<>();
        final List<Map<String, ?>> values = new ArrayList<>();
        final List<String> templates = new ArrayList<>();
        final RegionalSaleStore.Review sale = new RegionalSaleStore.Review(UUID.randomUUID(), UUID.randomUUID(),
                "Trader", new BigDecimal("25.00"), "DEBIT_INTENT", "origin-1", UUID.randomUUID(), 12, 1_000);
        final RegionalSaleAdminCommands admin;

        Fixture() {
            when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
            when(player.getUniqueId()).thenReturn(UUID.randomUUID());
            when(player.getName()).thenReturn("Staff");
            when(player.isOnline()).thenReturn(true);
            when(player.hasPermission(anyString())).thenReturn(true);
            when(console.getName()).thenReturn("CONSOLE");
            when(console.hasPermission(anyString())).thenReturn(true);
            when(store.review(sale.id())).thenReturn(Optional.of(sale));
            when(store.isOriginWorker(sale)).thenReturn(true);
            when(store.pendingPage(anyInt(), eq(20))).thenReturn(new RegionalSaleStore.ReviewPage(1, 1, 20, List.of(sale)));
            when(store.cancelReviewed(any(), any(), anyString(), anyString(), any(BooleanSupplier.class)))
                    .thenAnswer(call -> ((BooleanSupplier) call.getArgument(4)).getAsBoolean());
            doAnswer(call -> { async.add(call.getArgument(0)); return null; }).when(scheduler).runAsync(any(), any());
            doAnswer(call -> { owner.add(call.getArgument(1)); return null; }).when(scheduler).runEntity(any(), any(), any());
            doAnswer(call -> { owner.add(call.getArgument(0)); return null; }).when(scheduler).runGlobal(any(), any());
            when(writes.submit(any(UUID.class), any())).thenAnswer(call -> {
                Supplier<?> action = call.getArgument(1);
                CompletableFuture<Object> result = new CompletableFuture<>();
                queuedWrites.add(() -> {
                    try { result.complete(action.get()); }
                    catch (RuntimeException failure) { result.completeExceptionally(failure); }
                });
                return result;
            });
            doAnswer(call -> {
                templates.add(call.getArgument(1));
                Map<String, ?> placeholders = call.getArgument(2);
                values.add(placeholders);
                if (placeholders.get("token") instanceof UUID reviewToken) token.set(reviewToken);
                return null;
            }).when(messages).sendRaw(any(), anyString(), any());
            admin = new RegionalSaleAdminCommands(plugin, scheduler, messages, store, writes,
                    ignored -> authority.get(), () -> true, ignored -> offline.get(), clock::get);
        }

        CommandContext context(CommandSender sender, String... args) {
            return new CommandContext(sender, "edx", args, messages);
        }

        void preview() {
            admin.execute(context(console, "storage", "cancel", sale.id().toString(), "Investigated item loss"));
        }

        void offerReview() {
            preview();
            async.remove().run();
            owner.remove().run();
        }

        void confirm(UUID reviewToken) {
            admin.execute(context(console, "storage", "cancel", sale.id().toString(), "confirm", reviewToken.toString()));
        }
    }
}
