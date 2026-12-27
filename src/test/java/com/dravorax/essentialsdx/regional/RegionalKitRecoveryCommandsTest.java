package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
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

class RegionalKitRecoveryCommandsTest {
    private static final String REASON = "Reconciled inventory against the support backup";

    @Test void routeAndReadPermissionsAreCheckedBeforeStorage() {
        var f = new Fixture();
        assertFalse(f.admin.execute(new CommandContext(f.player, "edx", new String[]{"storage"}, f.messages)));
        when(f.player.hasPermission("essentialsdx.kits.review")).thenReturn(false);
        f.run(f.player, "pending", f.delivery.player().toString());
        assertTrue(f.async.isEmpty());
        verify(f.messages).send(f.player, "error.no-permission");
        verifyNoInteractions(f.store);
    }

    @Test void privatePendingResultDropsAfterPermissionOrSessionChange() {
        var f = new Fixture();
        f.run(f.player, "pending", f.delivery.player().toString());
        verifyNoInteractions(f.store);
        f.async.remove().run();
        verify(f.store).pending(f.delivery.player());
        assertTrue(f.values.isEmpty());
        when(f.player.hasPermission("essentialsdx.kits.review")).thenReturn(false);
        f.owner.remove().run();
        assertTrue(f.values.isEmpty());

        when(f.player.hasPermission("essentialsdx.kits.review")).thenReturn(true);
        f.run(f.player, "pending", f.delivery.player().toString());
        f.async.remove().run();
        f.session.set(new Object());
        f.owner.remove().run();
        assertTrue(f.values.isEmpty());
        f.run(f.player, "pending", f.delivery.player().toString());
        f.deliverRead();
        assertTrue(f.hasValue(f.delivery.operation()));
    }

    @Test void retireAndCloseSuppressOutstandingRequests() {
        var f = new Fixture();
        f.run(f.player, "pending", f.delivery.player().toString());
        f.admin.retire(f.playerId);
        f.run(f.player, "pending", f.delivery.player().toString());
        assertEquals(1, f.async.size());
        f.async.remove().run();
        verifyNoInteractions(f.store);
        f.preview(REASON);
        f.admin.close();
        f.async.remove().run();
        assertTrue(f.owner.isEmpty());
        verifyNoInteractions(f.store);
    }

    @Test void abandonmentRequiresLocalConsoleEvenWithGrantedPermission() {
        var f = new Fixture();
        RemoteConsoleCommandSender remote = mock(RemoteConsoleCommandSender.class, withSettings()
                .extraInterfaces(ConsoleCommandSender.class));
        when(remote.hasPermission(anyString())).thenReturn(true);
        f.run(f.player, "abandon", f.delivery.player().toString(), REASON);
        f.run(remote, "abandon", f.delivery.player().toString(), REASON);
        assertFalse(f.admin.suggestions(f.context(f.player, "")).contains("abandon"));
        assertFalse(f.admin.suggestions(f.context(remote, "")).contains("abandon"));
        assertTrue(f.admin.suggestions(f.context(f.console, "")).contains("abandon"));
        when(f.console.hasPermission("essentialsdx.kits.review.abandon")).thenReturn(false);
        f.preview(REASON);
        assertTrue(f.async.isEmpty());
        verifyNoInteractions(f.store);
    }

    @Test void malformedIdsAndReasonsDoNotReadStorage() {
        var f = new Fixture();
        f.run(f.console, "pending", "1-1-1-1-1");
        f.run(f.console, "audit", UUID.randomUUID().toString(), "extra");
        f.preview("short");
        f.preview("must not contain \ncontrols");
        f.preview("x".repeat(241));
        assertTrue(f.async.isEmpty());
        verifyNoInteractions(f.store);
    }

    @Test void wrongOriginAndActivePlayerCannotObtainAReviewToken() {
        var f = new Fixture();
        when(f.store.pending(f.delivery.player())).thenReturn(Optional.of(new RegionalKitStore.Pending(
                f.delivery.operation(), f.delivery.player(), "foreign-worker", f.delivery.session(), f.delivery.token())));
        f.preview(REASON);
        f.deliverRead();
        assertTrue(f.hasValue("foreign-worker"));
        assertNull(f.token.get());
        assertTrue(f.queuedWrites.isEmpty());

        when(f.store.pending(f.delivery.player())).thenReturn(Optional.of(f.delivery));
        f.offline.set(false);
        f.preview(REASON);
        f.deliverRead();
        assertNull(f.token.get());
    }

    @Test void reviewedAbandonmentUsesOriginalRecordAndReasonOnTheTargetsLaneExactlyOnce() {
        var f = new Fixture();
        f.preview(REASON);
        f.deliverRead();
        UUID token = f.token.get();
        assertNotNull(token);
        verify(f.store, never()).abandonReviewed(any(), anyString(), any());
        f.confirm(f.delivery.player(), token);
        verify(f.writes).submit(eq(f.delivery.player()), any());
        verify(f.store, never()).abandonReviewed(any(), anyString(), any());
        f.queuedWrites.remove().run();
        verify(f.store).abandonReviewed(eq(f.delivery), eq(REASON), any());
        f.owner.remove().run();
        assertTrue(f.hasValue("Kɪᴛ ᴀʙᴀɴᴅᴏɴᴍᴇɴᴛ ᴀᴜᴅɪᴛᴇᴅ"));
        f.confirm(f.delivery.player(), token);
        assertTrue(f.queuedWrites.isEmpty());
        verify(f.store, times(1)).abandonReviewed(any(), anyString(), any());
    }

    @Test void expiredAndWrongPlayerTokensCannotAuthorizeWrites() {
        var f = new Fixture();
        f.preview(REASON);
        f.deliverRead();
        f.confirm(UUID.randomUUID(), f.token.get());
        assertTrue(f.queuedWrites.isEmpty());
        f.preview(REASON);
        f.deliverRead();
        f.time.addAndGet(TimeUnit.SECONDS.toNanos(60));
        f.confirm(f.delivery.player(), f.token.get());
        assertTrue(f.queuedWrites.isEmpty());
        verifyNoInteractions(f.writes);
    }

    @Test void queuedAbandonmentFailsIfPlayerRejoinsOrAuthorizationExpires() {
        var f = new Fixture();
        f.preview(REASON);
        f.deliverRead();
        f.confirm(f.delivery.player(), f.token.get());
        f.offline.set(false);
        f.queuedWrites.remove().run();
        f.owner.remove().run();
        verify(f.store, never()).abandonReviewed(any(), anyString(), any());

        f.offline.set(true);
        f.preview(REASON);
        f.deliverRead();
        f.confirm(f.delivery.player(), f.token.get());
        f.time.addAndGet(TimeUnit.SECONDS.toNanos(1));
        f.queuedWrites.remove().run();
        f.owner.remove().run();
        verify(f.store, never()).abandonReviewed(any(), anyString(), any());
    }

    @Test void auditRendersOperatorReasonAsAPlainPlaceholder() {
        var f = new Fixture();
        String reason = "<click:run_command:'/op Bad'>check inventory</click>";
        when(f.store.abandonment(f.delivery.operation())).thenReturn(Optional.of(new RegionalKitStore.Abandonment(
                f.delivery.operation(), f.delivery.player(), f.delivery.worker(), reason, 2)));
        f.run(f.player, "audit", f.delivery.operation().toString());
        f.deliverRead();
        assertTrue(f.hasValue(reason));
        assertTrue(f.hasValue(2));
        assertFalse(f.templates.stream().anyMatch(text -> text.contains(reason)));
    }

    private static final class Fixture {
        final JavaPlugin plugin = mock(JavaPlugin.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final MessageService messages = mock(MessageService.class);
        final RegionalKitStore store = mock(RegionalKitStore.class);
        final PlayerWriteQueue writes = mock(PlayerWriteQueue.class);
        final ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        final Player player = mock(Player.class);
        final UUID playerId = UUID.randomUUID();
        final RegionalKitStore.Pending delivery = new RegionalKitStore.Pending(UUID.randomUUID(), UUID.randomUUID(),
                "origin-worker", UUID.randomUUID(), 21);
        final AtomicReference<Object> session = new AtomicReference<>(new Object());
        final AtomicReference<UUID> token = new AtomicReference<>();
        final AtomicBoolean offline = new AtomicBoolean(true);
        final AtomicLong time = new AtomicLong();
        final Queue<Runnable> async = new ArrayDeque<>();
        final Queue<Runnable> owner = new ArrayDeque<>();
        final Queue<Runnable> queuedWrites = new ArrayDeque<>();
        final List<Map<String, ?>> values = new ArrayList<>();
        final List<String> templates = new ArrayList<>();
        final RegionalKitRecoveryCommands admin;

        Fixture() {
            when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
            when(player.getUniqueId()).thenReturn(playerId);
            when(player.isOnline()).thenReturn(true);
            when(player.hasPermission(anyString())).thenReturn(true);
            when(console.hasPermission(anyString())).thenReturn(true);
            when(store.pending(delivery.player())).thenReturn(Optional.of(delivery));
            when(store.abandonReviewed(any(), anyString(), any())).thenAnswer(call ->
                    call.<BooleanSupplier>getArgument(2).getAsBoolean());
            doAnswer(call -> { async.add(call.getArgument(0)); return null; }).when(scheduler).runAsync(any(), any());
            doAnswer(call -> { owner.add(call.getArgument(1)); return null; }).when(scheduler).runEntity(any(), any(), any());
            doAnswer(call -> { owner.add(call.getArgument(0)); return null; }).when(scheduler).runGlobal(any(), any());
            when(writes.submit(any(UUID.class), any())).thenAnswer(call -> {
                Supplier<?> action = call.getArgument(1);
                var result = new CompletableFuture<Object>();
                queuedWrites.add(() -> {
                    try { result.complete(action.get()); }
                    catch (RuntimeException failure) { result.completeExceptionally(failure); }
                });
                return result;
            });
            doAnswer(call -> {
                templates.add(call.getArgument(1));
                Map<String, ?> model = call.getArgument(2);
                values.add(model);
                if (model.get("token") instanceof UUID issued) token.set(issued);
                return null;
            }).when(messages).sendRaw(any(), anyString(), any());
            admin = new RegionalKitRecoveryCommands(plugin, scheduler, messages, store, writes,
                    ignored -> session.get(), () -> true, ignored -> offline.get(), "origin-worker", time::get);
        }

        CommandContext context(CommandSender sender, String... arguments) {
            String[] routed = new String[arguments.length + 1];
            routed[0] = "kit-storage";
            System.arraycopy(arguments, 0, routed, 1, arguments.length);
            return new CommandContext(sender, "edx", routed, messages);
        }

        void run(CommandSender sender, String... arguments) { assertTrue(admin.execute(context(sender, arguments))); }
        void preview(String reason) { run(console, "abandon", delivery.player().toString(), reason); }
        void confirm(UUID target, UUID issued) { run(console, "abandon", target.toString(), "confirm", issued.toString()); }
        void deliverRead() { async.remove().run(); owner.remove().run(); }
        boolean hasValue(Object value) { return values.stream().anyMatch(model -> model.containsValue(value)); }
    }
}
