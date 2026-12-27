package com.dravorax.essentialsdx.platform;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class PlatformSchedulerTest {
    @Test void coldGeneratedSpigotChunkIsReallyLoadedAndGenericTicketIsReplacedBeforeRelease() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            var tasks = new java.util.ArrayDeque<Runnable>(); var nativeScheduler = mock(BukkitScheduler.class);
            when(nativeScheduler.runTask(any(Plugin.class), any(Runnable.class)))
                    .thenAnswer(call -> { tasks.add(call.getArgument(1)); return mock(org.bukkit.scheduler.BukkitTask.class); });
            bukkit.when(Bukkit::getScheduler).thenReturn(nativeScheduler);
            var plugin = plugin(); var world = mock(org.bukkit.World.class); var loaded = new java.util.concurrent.atomic.AtomicBoolean();
            when(world.isChunkGenerated(2, -2)).thenReturn(true);
            when(world.isChunkLoaded(2, -2)).thenAnswer(call -> loaded.get());
            when(world.loadChunk(2, -2, false)).thenAnswer(call -> { loaded.set(true); return true; });
            try (var scheduler = new PlatformScheduler(plugin, false, new QueuedExecutor())) {
                var lease = scheduler.retainChunks(List.of(new org.bukkit.Location(world, 33, 64, -17)), false);
                assertFalse(lease.ready().toCompletableFuture().isDone());
                tasks.remove().run(); assertTrue(lease.ready().toCompletableFuture().join());
                var order = inOrder(world);
                order.verify(world).loadChunk(2, -2, false);
                order.verify(world).addPluginChunkTicket(2, -2, plugin);
                order.verify(world).unloadChunkRequest(2, -2);
                verify(world, never()).getChunkAt(anyInt(), anyInt(), anyBoolean());
                verify(world, never()).getChunkAt(anyInt(), anyInt());
                assertEquals(1, scheduler.retainedChunks()); lease.close(); tasks.remove().run();
                verify(world).removePluginChunkTicket(2, -2, plugin); assertEquals(0, scheduler.retainedChunks());
            }
        }
    }

    @Test void alreadyLoadedSpigotChunkKeepsOtherGenericRequestsAndMissingOrPartialChunksAreRejected() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            var tasks = new java.util.ArrayDeque<Runnable>(); var nativeScheduler = mock(BukkitScheduler.class);
            when(nativeScheduler.runTask(any(Plugin.class), any(Runnable.class)))
                    .thenAnswer(call -> { tasks.add(call.getArgument(1)); return mock(org.bukkit.scheduler.BukkitTask.class); });
            bukkit.when(Bukkit::getScheduler).thenReturn(nativeScheduler);
            var plugin = plugin(); var world = mock(org.bukkit.World.class);
            when(world.isChunkGenerated(0, 0)).thenReturn(true); when(world.isChunkLoaded(0, 0)).thenReturn(true);
            when(world.isChunkGenerated(2, 0)).thenReturn(true); // Persisted protochunk, not FULL.
            try (var scheduler = new PlatformScheduler(plugin, false, new QueuedExecutor())) {
                var lease = scheduler.retainChunks(List.of(new org.bukkit.Location(world, 0, 64, 0)), false);
                tasks.remove().run(); assertTrue(lease.ready().toCompletableFuture().join());
                verify(world, never()).loadChunk(0, 0, false); verify(world, never()).unloadChunkRequest(0, 0);
                lease.close(); tasks.remove().run();
                var absent = scheduler.retainChunks(List.of(new org.bukkit.Location(world, 16, 64, 0)), false);
                tasks.remove().run(); assertFalse(absent.ready().toCompletableFuture().join());
                verify(world, never()).loadChunk(1, 0, false);
                var partial = scheduler.retainChunks(List.of(new org.bukkit.Location(world, 32, 64, 0)), false);
                tasks.remove().run(); assertFalse(partial.ready().toCompletableFuture().join());
                verify(world).loadChunk(2, 0, false); verify(world, never()).addPluginChunkTicket(eq(2), eq(0), any());
                verify(world, never()).unloadChunkRequest(2, 0); assertEquals(0, scheduler.retainedChunks());
            }
        }
    }

    @Test void retainedChunksKeepOneReferenceCountedTicketAndReleaseOnlyAfterLastLease() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getScheduler).thenReturn(mock(BukkitScheduler.class));
            var plugin = plugin(); var world = mock(org.bukkit.World.class);
            when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
            try (var scheduler = spy(new PlatformScheduler(plugin, false, new QueuedExecutor()))) {
                doReturn(true).when(scheduler).ownsChunk(eq(world), anyInt(), anyInt());
                doReturn(java.util.concurrent.CompletableFuture.completedFuture(true)).when(scheduler).loadChunk(any());
                doAnswer(call -> { call.<Runnable>getArgument(1).run(); return null; }).when(scheduler).runRegion(any(), any(), any());
                var location = new org.bukkit.Location(world, 33, 64, -17);
                var first = scheduler.retainChunks(List.of(location, location.clone()));
                var second = scheduler.retainChunks(List.of(location));
                assertTrue(first.ready().toCompletableFuture().join()); assertTrue(second.ready().toCompletableFuture().join());
                assertEquals(1, scheduler.retainedChunks()); verify(world, times(1)).addPluginChunkTicket(2, -2, plugin);
                first.close(); first.close(); verify(world, never()).removePluginChunkTicket(anyInt(), anyInt(), any());
                second.close(); assertEquals(0, scheduler.retainedChunks()); verify(world).removePluginChunkTicket(2, -2, plugin);
            }
        }
    }

    @Test void cancellationBeforeNativeLoadCannotAcquireLateTicketAndDoesNotPretendIoHasFinished() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getScheduler).thenReturn(mock(BukkitScheduler.class));
            var world = mock(org.bukkit.World.class);
            try (var scheduler = spy(new PlatformScheduler(plugin(), false, new QueuedExecutor()))) {
                var nativeLoad = new java.util.concurrent.CompletableFuture<Boolean>();
                doReturn(nativeLoad).when(scheduler).loadChunk(any());
                var lease = scheduler.retainChunks(List.of(new org.bukkit.Location(world, 0, 64, 0)));
                lease.close(); assertFalse(lease.ready().toCompletableFuture().isDone());
                nativeLoad.complete(true); assertFalse(lease.ready().toCompletableFuture().join());
                verifyNoInteractions(world); assertEquals(0, scheduler.retainedChunks());
            }
        }
    }

    @Test void foliaGeneratedChunkWaitsForTicketPromotionWithoutReadingBlocks() {
        try (var scheduler = spy(new PlatformScheduler(plugin(), true, new QueuedExecutor()))) {
            var world = mock(org.bukkit.World.class); var tasks = new java.util.ArrayDeque<Runnable>();
            doReturn(true).when(scheduler).ownsChunk(eq(world), anyInt(), anyInt());
            doReturn(java.util.concurrent.CompletableFuture.completedFuture(true)).when(scheduler).loadChunk(any());
            doAnswer(call -> { tasks.add(call.getArgument(1)); return null; }).when(scheduler).runRegion(any(), any(), any());
            var lease = scheduler.retainChunks(List.of(new org.bukkit.Location(world, 0, 64, 0)));
            tasks.remove().run(); assertFalse(lease.ready().toCompletableFuture().isDone());
            when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
            tasks.remove().run(); assertTrue(lease.ready().toCompletableFuture().join());
            verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
            lease.close(); tasks.remove().run(); assertEquals(0, scheduler.retainedChunks());
        }
    }
    @Test void shutdownReleasesRetainedTicketsAndLateLeaseCloseCannotDoubleRelease() {
        var plugin = plugin(); var world = mock(org.bukkit.World.class);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        var scheduler = spy(new PlatformScheduler(plugin, true, new QueuedExecutor()));
        doReturn(true).when(scheduler).ownsChunk(eq(world), anyInt(), anyInt());
        doReturn(java.util.concurrent.CompletableFuture.completedFuture(true)).when(scheduler).loadChunk(any());
        var queued = new java.util.ArrayDeque<Runnable>();
        doAnswer(call -> { queued.add(call.getArgument(1)); return null; }).when(scheduler).runRegion(any(), any(), any());
        var lease = scheduler.retainChunks(List.of(new org.bukkit.Location(world, 0, 64, 0)));
        queued.remove().run(); assertTrue(lease.ready().toCompletableFuture().join());
        scheduler.close(); lease.close(); verify(world).removePluginChunkTickets(plugin);
        while (!queued.isEmpty()) queued.remove().run(); assertEquals(0, scheduler.retainedChunks());
        verify(world, never()).removePluginChunkTicket(anyInt(), anyInt(), any());
    }

    @Test void retainedFootprintRejectsMoreThanNineChunksBeforeLoading() {
        try (var scheduler = spy(new PlatformScheduler(plugin(), true, new QueuedExecutor()))) {
            var location = new org.bukkit.Location(mock(org.bukkit.World.class), 0, 64, 0);
            assertFalse(scheduler.retainChunks(java.util.Collections.nCopies(10, location)).ready().toCompletableFuture().join());
            verify(scheduler, never()).loadChunk(any());
        }
    }

    @Test void rejectedGlobalAndRepeatingWorkNotifiesCallerWithoutLeakingCounters() {
        var nativeScheduler = mock(BukkitScheduler.class);
        when(nativeScheduler.runTask(any(Plugin.class), any(Runnable.class))).thenThrow(new IllegalStateException("closed"));
        when(nativeScheduler.runTaskTimer(any(Plugin.class), any(Runnable.class), anyLong(), anyLong())).thenThrow(new IllegalStateException("closed"));
        try (var bukkit = mockStatic(Bukkit.class); var scheduler = new PlatformScheduler(plugin(), false, new QueuedExecutor())) {
            bukkit.when(Bukkit::getScheduler).thenReturn(nativeScheduler);
            var rejected = new AtomicInteger(); var ran = new AtomicInteger();
            scheduler.runGlobal(ran::incrementAndGet, rejected::incrementAndGet);
            scheduler.runGlobalAtFixedRate(ran::incrementAndGet, 1, 20, rejected::incrementAndGet).run();
            assertEquals(2, rejected.get()); assertEquals(0, ran.get());
            assertEquals(0, scheduler.pendingTasks()); assertEquals(0, scheduler.repeatingTasks());
        }
    }

    @Test void missingFoliaGlobalApiRejectsAndClosedSchedulerRejectsImmediately() {
        try (var bukkit = mockStatic(Bukkit.class); var scheduler = new PlatformScheduler(plugin(), true, new QueuedExecutor())) {
            bukkit.when(Bukkit::getServer).thenReturn(mock(org.bukkit.Server.class));
            var rejected = new AtomicInteger(); Runnable never = () -> fail("Must not run");
            scheduler.runGlobal(never, rejected::incrementAndGet);
            scheduler.runGlobalAtFixedRate(never, 1, 20, rejected::incrementAndGet);
            assertEquals(2, rejected.get()); assertEquals(0, scheduler.repeatingTasks());
            scheduler.close();
            scheduler.runGlobal(never, rejected::incrementAndGet);
            scheduler.runGlobalAtFixedRate(never, 1, 20, rejected::incrementAndGet);
            assertEquals(4, rejected.get());
        }
    }

    @Test void repeatingCancellationIsIdempotentEvenWhenNativeCancelThrows() {
        var nativeScheduler = mock(BukkitScheduler.class); var task = mock(org.bukkit.scheduler.BukkitTask.class);
        when(nativeScheduler.runTaskTimer(any(Plugin.class), any(Runnable.class), anyLong(), anyLong())).thenReturn(task);
        doThrow(new IllegalStateException("already closed")).when(task).cancel();
        try (var bukkit = mockStatic(Bukkit.class); var scheduler = new PlatformScheduler(plugin(), false, new QueuedExecutor())) {
            bukkit.when(Bukkit::getScheduler).thenReturn(nativeScheduler);
            Runnable cancel = scheduler.runGlobalAtFixedRate(() -> {}, 1, 20, () -> fail("not rejected"));
            assertEquals(1, scheduler.repeatingTasks());
            assertThrows(IllegalStateException.class, cancel::run);
            assertEquals(0, scheduler.repeatingTasks()); assertDoesNotThrow(cancel::run); verify(task, times(1)).cancel();
        }
    }

    public interface ChunkOwnershipApi { boolean isOwnedByCurrentRegion(org.bukkit.World world, int chunkX, int chunkZ); }
    @Test void foliaOwnershipUsesChunkCoordinatesAndFailsClosedWithoutApi() {
        var world = mock(org.bukkit.World.class);
        var server = mock(org.bukkit.Server.class, withSettings().extraInterfaces(ChunkOwnershipApi.class));
        when(((ChunkOwnershipApi) server).isOwnedByCurrentRegion(world, 1, -2)).thenReturn(true);
        try (var bukkit = mockStatic(Bukkit.class); var scheduler = new PlatformScheduler(plugin(), true, new QueuedExecutor())) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            assertTrue(scheduler.ownsChunk(world, 1, -2)); assertFalse(scheduler.ownsChunk(world, 0, 0));
        }
        try (var bukkit = mockStatic(Bukkit.class); var scheduler = new PlatformScheduler(plugin(), true, new QueuedExecutor())) {
            bukkit.when(Bukkit::getServer).thenReturn(mock(org.bukkit.Server.class));
            assertFalse(scheduler.ownsChunk(world, 1, -2));
        }
    }
    @Test void spigotOwnershipRequiresMainThread() {
        try (var bukkit = mockStatic(Bukkit.class); var scheduler = new PlatformScheduler(plugin(), false, new QueuedExecutor())) {
            bukkit.when(Bukkit::getScheduler).thenReturn(mock(BukkitScheduler.class));
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
            assertFalse(scheduler.ownsChunk(mock(org.bukkit.World.class), 0, 0));
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            assertTrue(scheduler.ownsChunk(mock(org.bukkit.World.class), 0, 0));
        }
    }
    @Test void areaLoadWaitsForEveryChunkWithoutBlockingAndEnforcesBudget() {
        var scheduler = mock(PlatformScheduler.class, CALLS_REAL_METHODS);
        var first = new org.bukkit.Location(mock(org.bukkit.World.class), 0, 64, 0);
        var second = first.clone().add(16, 0, 0);
        var a = new java.util.concurrent.CompletableFuture<Boolean>(); var b = new java.util.concurrent.CompletableFuture<Boolean>();
        doReturn(a).when(scheduler).loadChunk(first); doReturn(b).when(scheduler).loadChunk(second);
        var loaded = scheduler.loadChunks(List.of(first, second)).toCompletableFuture();
        a.complete(true); assertFalse(loaded.isDone()); b.complete(false); assertFalse(loaded.join());
        clearInvocations(scheduler);
        assertFalse(scheduler.loadChunks(java.util.Collections.nCopies(10, first)).toCompletableFuture().join());
        verify(scheduler, never()).loadChunk(any());
    }
    @Test void queuedAsyncWorkRejectsExactlyOnceOnCloseEvenIfExecutorRunsItLate() {
        final Plugin plugin = plugin();
        final QueuedExecutor executor = new QueuedExecutor();
        final PlatformScheduler scheduler = new PlatformScheduler(plugin, true, executor);
        final AtomicInteger executed = new AtomicInteger();
        final AtomicInteger rejected = new AtomicInteger();
        scheduler.runAsync(executed::incrementAndGet, rejected::incrementAndGet);
        assertEquals(1, scheduler.activeAsyncTasks());
        final Runnable late = executor.queue.getFirst();
        scheduler.close();
        scheduler.close();
        late.run();
        assertEquals(0, executed.get());
        assertEquals(1, rejected.get());
        assertEquals(0, scheduler.activeAsyncTasks());
        assertTrue(executor.isShutdown());
    }

    @Test void completedAsyncWorkIsNotRejectedByClose() {
        final QueuedExecutor executor = new QueuedExecutor();
        final PlatformScheduler scheduler = new PlatformScheduler(plugin(), true, executor);
        final AtomicInteger executed = new AtomicInteger();
        final AtomicInteger rejected = new AtomicInteger();
        scheduler.runAsync(executed::incrementAndGet, rejected::incrementAndGet);
        executor.queue.getFirst().run();
        scheduler.close();
        assertEquals(1, executed.get());
        assertEquals(0, rejected.get());
        assertEquals(0, scheduler.activeAsyncTasks());
    }

    @Test void shutdownLetsRunningStorageWorkFinishWithoutInterruption() throws Exception {
        var executor = spy(java.util.concurrent.Executors.newSingleThreadExecutor());
        var scheduler = new PlatformScheduler(plugin(), true, executor);
        var started = new java.util.concurrent.CountDownLatch(1);
        var committed = new java.util.concurrent.CompletableFuture<Void>();
        var duringShutdown = new java.util.concurrent.CountDownLatch(1);
        doAnswer(call -> {
            call.callRealMethod();
            duringShutdown.countDown();
            return null;
        }).when(executor).shutdown();
        try (scheduler) {
            scheduler.runAsync(() -> {
                started.countDown();
                try {
                    if (!duringShutdown.await(3, TimeUnit.SECONDS)) throw new IllegalStateException("Shutdown did not start");
                    committed.complete(null);
                } catch (InterruptedException interrupted) {
                    committed.completeExceptionally(interrupted);
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue(started.await(3, TimeUnit.SECONDS));
            scheduler.close();
            committed.get(3, TimeUnit.SECONDS);
            assertEquals(0, scheduler.activeAsyncTasks());
            verify(executor, never()).shutdownNow();
        }
    }

    @Test void postShutdownAsyncSubmissionIsRejectedWithoutBeingQueued() {
        final QueuedExecutor executor = new QueuedExecutor();
        final PlatformScheduler scheduler = new PlatformScheduler(plugin(), true, executor);
        scheduler.close();
        final Runnable work = mock(Runnable.class);
        final Runnable rejected = mock(Runnable.class);
        scheduler.runAsync(work, rejected);
        verify(rejected).run();
        verifyNoInteractions(work);
        assertTrue(executor.queue.isEmpty());
        assertEquals(0, scheduler.activeAsyncTasks());
    }

    @Test void queuedEntityRetirementRunsOnceAndLateCallbackCannotAct() {
        final Plugin plugin = plugin();
        final BukkitScheduler bukkitScheduler = mock(BukkitScheduler.class);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getScheduler).thenReturn(bukkitScheduler);
            final PlatformScheduler scheduler = new PlatformScheduler(plugin, false, new QueuedExecutor());
            final Player player = mock(Player.class);
            when(player.isOnline()).thenReturn(true);
            final Runnable work = mock(Runnable.class);
            final Runnable retired = mock(Runnable.class);
            scheduler.runEntity(player, work, retired);
            final ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);
            verify(bukkitScheduler).runTaskLater(eq(plugin), callback.capture(), eq(1L));
            assertEquals(1, scheduler.pendingTasks());
            scheduler.close();
            callback.getValue().run();
            verify(retired).run();
            verifyNoInteractions(work);
            assertEquals(0, scheduler.pendingTasks());
        }
    }

    @Test void queuedBukkitOwnerTaskRejectsAnOldLoginEvenWhenSpigotReportsItsUuidOnline() {
        final Plugin plugin = plugin();
        final BukkitScheduler nativeScheduler = mock(BukkitScheduler.class);
        try (var bukkit = mockStatic(Bukkit.class);
             var scheduler = new PlatformScheduler(plugin, false, new QueuedExecutor())) {
            bukkit.when(Bukkit::getScheduler).thenReturn(nativeScheduler);
            var id = java.util.UUID.randomUUID();
            Player retiredPlayer = mock(Player.class), reconnectedPlayer = mock(Player.class);
            when(retiredPlayer.getUniqueId()).thenReturn(id);
            // Matches native Spigot CraftPlayer.isOnline(): the UUID is present,
            // even though the current server player is a different login object.
            when(retiredPlayer.isOnline()).thenReturn(true);
            bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(retiredPlayer);
            Runnable work = mock(Runnable.class), retired = mock(Runnable.class);
            scheduler.runEntity(retiredPlayer, work, retired);
            var callback = ArgumentCaptor.forClass(Runnable.class);
            verify(nativeScheduler).runTaskLater(eq(plugin), callback.capture(), eq(1L));
            bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(reconnectedPlayer);
            callback.getValue().run();
            callback.getValue().run();
            verify(retired).run();
            verifyNoInteractions(work);
            assertEquals(0, scheduler.pendingTasks());
        }
    }

    @Test void delayedBukkitOwnerTaskStillRunsForTheExactCurrentLogin() {
        final Plugin plugin = plugin();
        final BukkitScheduler nativeScheduler = mock(BukkitScheduler.class);
        try (var bukkit = mockStatic(Bukkit.class);
             var scheduler = new PlatformScheduler(plugin, false, new QueuedExecutor())) {
            bukkit.when(Bukkit::getScheduler).thenReturn(nativeScheduler);
            var id = java.util.UUID.randomUUID();
            Player player = mock(Player.class);
            when(player.getUniqueId()).thenReturn(id);
            when(player.isOnline()).thenReturn(true);
            bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(player);
            Runnable work = mock(Runnable.class), retired = mock(Runnable.class);
            scheduler.runLaterEntity(player, work, retired, 20L);
            var callback = ArgumentCaptor.forClass(Runnable.class);
            verify(nativeScheduler).runTaskLater(eq(plugin), callback.capture(), eq(20L));
            callback.getValue().run();
            callback.getValue().run();
            verify(work).run();
            verifyNoInteractions(retired);
            assertEquals(0, scheduler.pendingTasks());
        }
    }

    @Test void bukkitCancellationFailureDoesNotLeakExecutor() {
        final Plugin plugin = plugin();
        final QueuedExecutor executor = new QueuedExecutor();
        final BukkitScheduler bukkitScheduler = mock(BukkitScheduler.class);
        doThrow(new IllegalStateException("scheduler already stopped")).when(bukkitScheduler).cancelTasks(plugin);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getScheduler).thenReturn(bukkitScheduler);
            final PlatformScheduler scheduler = new PlatformScheduler(plugin, false, executor);
            assertDoesNotThrow(scheduler::close);
            assertTrue(executor.isShutdown());
        }
    }

    private static Plugin plugin() {
        final Plugin plugin = mock(Plugin.class);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("PlatformSchedulerTest"));
        return plugin;
    }

    private static final class QueuedExecutor extends AbstractExecutorService {
        private final List<Runnable> queue = new ArrayList<>();
        private boolean shutdown;
        @Override public void execute(final Runnable command) { queue.add(command); }
        @Override public void shutdown() { shutdown = true; }
        @Override public List<Runnable> shutdownNow() { shutdown = true; return List.copyOf(queue); }
        @Override public boolean isShutdown() { return shutdown; }
        @Override public boolean isTerminated() { return shutdown; }
        @Override public boolean awaitTermination(final long timeout, final TimeUnit unit) { return shutdown; }
    }
}
