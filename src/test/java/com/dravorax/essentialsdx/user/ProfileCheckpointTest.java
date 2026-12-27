package com.dravorax.essentialsdx.user;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProfileCheckpointTest {
    @TempDir Path root;
    private final AtomicLong clock = new AtomicLong(1000);
    private final ArrayDeque<Runnable> writes = new ArrayDeque<>();
    private final AtomicReference<Runnable> tick = new AtomicReference<>();
    private final Runnable cancel = mock(Runnable.class);
    private PlatformScheduler scheduler;

    private PlayerProfileRepository open() {
        var plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(root.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        scheduler = mock(PlatformScheduler.class);
        doAnswer(call -> { writes.add(call.getArgument(0)); return null; })
                .when(scheduler).runAsync(any(), any());
        when(scheduler.runGlobalAtFixedRate(any(), eq(1200L), eq(1200L), any()))
                .thenAnswer(call -> { tick.set(call.getArgument(0)); return cancel; });
        var repository = new PlayerProfileRepository(plugin, scheduler, "profiles.yml", clock::get);
        repository.load();
        return repository;
    }

    private long saved(UUID id) {
        return com.dravorax.essentialsdx.storage.AtomicYamlStore.load(root.resolve("profiles.yml"))
                .getLong("players." + id + ".playtime-millis");
    }

    @Test void nicknameAcknowledgementWaitsForDurableWriteAndSurvivesReload() {
        var repo=open(); UUID id=UUID.randomUUID();
        var saved=repo.nicknameDurably(id,"Player","Lime"); assertFalse(saved.isDone());
        assertTrue(repo.find(id).isEmpty(), "Readers retain the committed profile until disk success");
        writes.remove().run(); assertTrue(saved.isDone()); assertDoesNotThrow(saved::join);
        repo.close(); var restored=open(); assertEquals("Lime",restored.find(id).orElseThrow().nickname()); restored.close();
    }
    @Test void failedProfileBarrierNeverAcknowledgesAndRetryCanRecover() {
        var repo=open(); UUID id=UUID.randomUUID(); var saved=repo.nicknameDurably(id,"Player","Lime");
        try(var disk=mockStatic(com.dravorax.essentialsdx.storage.AtomicYamlStore.class)) {
            disk.when(()->com.dravorax.essentialsdx.storage.AtomicYamlStore.write(any(),anyString(),anyString())).thenThrow(new java.io.IOException("disk full"));
            writes.remove().run();
        }
        assertThrows(java.util.concurrent.CompletionException.class,saved::join);
        assertTrue(repo.find(id).isEmpty(), "Failed staged metadata must never publish");
        var retry=repo.nicknameDurably(id,"Player","Lime"); writes.remove().run(); assertDoesNotThrow(retry::join);
        assertEquals("Lime",repo.find(id).orElseThrow().nickname()); repo.close();
    }
    @Test void profileBarrierAdmissionIsBoundedAndCloseSettlesQueuedAcknowledgements() {
        var repo=open(); var admitted=new java.util.ArrayList<java.util.concurrent.CompletableFuture<Void>>();
        for(int i=0;i<128;i++) admitted.add(repo.flushDurably());
        assertThrows(java.util.concurrent.CompletionException.class,()->repo.flushDurably().join());
        repo.close(); admitted.forEach(future->assertDoesNotThrow(future::join)); assertEquals(1,writes.size());
        writes.remove().run(); assertThrows(java.util.concurrent.CompletionException.class,()->repo.flushDurably().join());
    }

    @Test void queuedJoinNicknameAndQuitCommitTogetherInOrderWithoutDoubleCounting() {
        var repo=open(); UUID id=UUID.randomUUID();
        var joined=repo.joinDurably(id,"Player",1000); var nick=repo.nicknameDurably(id,"Player","Lime");
        clock.set(6000); var quit=repo.quitDurably(id,"Player",6000);
        assertTrue(repo.find(id).isEmpty()); assertEquals(1,writes.size());
        writes.remove().run(); assertDoesNotThrow(joined::join); assertDoesNotThrow(nick::join); assertDoesNotThrow(quit::join);
        assertEquals(5000,repo.playtimeMillis(id,7000)); assertEquals(5000,saved(id)); assertEquals("Lime",repo.find(id).orElseThrow().nickname());
        repo.close();
    }
    @Test void stagedProfileQueueIsBoundedAndCloseCommitsAcceptedChangesBeforePublishing() {
        var repo=open(); var accepted=new java.util.ArrayList<java.util.concurrent.CompletableFuture<PlayerProfileRepository.Profile>>();
        for(int i=0;i<128;i++)accepted.add(repo.joinDurably(UUID.randomUUID(),"Player",1000));
        UUID rejected=UUID.randomUUID(); assertThrows(java.util.concurrent.CompletionException.class,()->repo.joinDurably(rejected,"Player",1000).join());
        assertTrue(repo.find(rejected).isEmpty()); repo.close(); accepted.forEach(future->assertDoesNotThrow(future::join));
        assertThrows(java.util.concurrent.CompletionException.class,()->repo.joinDurably(UUID.randomUUID(),"Late",2000).join());
    }
    @Test void mutationsArrivingDuringDiskWriteWaitForNextCommitAndDoNotPublishEarly() {
        var repo=open(); UUID id=UUID.randomUUID(); var first=repo.nicknameDurably(id,"Player","First");
        var later=new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CompletableFuture<Void>>();
        try(var disk=mockStatic(com.dravorax.essentialsdx.storage.AtomicYamlStore.class,CALLS_REAL_METHODS)) {
            disk.when(()->com.dravorax.essentialsdx.storage.AtomicYamlStore.write(any(),anyString(),anyString())).thenAnswer(call->{
                assertTrue(repo.find(id).isEmpty()); later.set(repo.nicknameDurably(id,"Player","Second")); return call.callRealMethod();
            });
            writes.remove().run();
        }
        assertDoesNotThrow(first::join); assertFalse(later.get().isDone()); assertEquals("First",repo.find(id).orElseThrow().nickname());
        writes.remove().run(); assertDoesNotThrow(later.get()::join); assertEquals("Second",repo.find(id).orElseThrow().nickname()); repo.close();
    }

    @Test void activeCheckpointPersistsElapsedTimeWithoutCountingItTwiceOnQuit() {
        var repo = open(); repo.startCheckpoints(60);
        UUID id = UUID.randomUUID(); repo.join(id, "Player", clock.get());
        writes.remove().run();
        clock.set(5000); tick.get().run(); writes.remove().run();
        assertEquals(4000, saved(id));
        assertEquals(4000, repo.playtimeMillis(id, clock.get()));
        clock.set(6000); repo.quit(id, "Player", clock.get()); writes.remove().run();
        assertEquals(5000, saved(id));
        repo.close(); assertEquals(5000, saved(id));
        verify(cancel).run();
    }

    @Test void repeatedTicksCoalesceAndIdleOfflineProfilesDoNotWrite() {
        var repo = open(); repo.startCheckpoints(60);
        tick.get().run(); assertTrue(writes.isEmpty());
        UUID id = UUID.randomUUID(); repo.join(id, "Player", clock.get());
        for (int i = 0; i < 100; i++) tick.get().run();
        assertEquals(1, writes.size()); writes.remove().run(); assertTrue(writes.isEmpty());
        repo.quit(id, "Player", clock.get()); writes.remove().run();
        tick.get().run(); assertTrue(writes.isEmpty()); repo.close();
    }

    @Test void failedOfflineWriteRetriesOnNextTickWithoutNewPlayerEvents() throws Exception {
        var repo = open(); repo.startCheckpoints(60);
        UUID id = UUID.randomUUID(); repo.join(id, "Player", clock.get());
        clock.set(2000); repo.quit(id, "Player", clock.get());
        Files.createDirectory(root.resolve("profiles.yml"));
        writes.remove().run(); assertTrue(writes.isEmpty(), "No tight retry loop");
        Files.delete(root.resolve("profiles.yml")); // Empty test-owned obstruction only.
        tick.get().run(); assertEquals(1, writes.size()); writes.remove().run();
        assertEquals(1000, saved(id)); repo.close();
    }

    @Test void rejectedAsyncAdmissionIsRetriedByTimerAndCloseRetiresCallbacks() {
        var repo = open(); repo.startCheckpoints(60);
        doAnswer(call -> { call.<Runnable>getArgument(1).run(); throw new java.util.concurrent.RejectedExecutionException("injected"); })
                .when(scheduler).runAsync(any(), any());
        UUID id = UUID.randomUUID(); assertDoesNotThrow(() -> repo.join(id, "Player", clock.get()));
        doAnswer(call -> { writes.add(call.getArgument(0)); return null; })
                .when(scheduler).runAsync(any(), any());
        clock.set(3000); tick.get().run(); assertEquals(1, writes.size());
        repo.close(); assertEquals(2000, saved(id));
        writes.remove().run(); tick.get().run();
        assertTrue(writes.isEmpty()); assertEquals(2000, saved(id));
        repo.close(); verify(cancel, times(1)).run();
    }

    @Test void duplicateJoinDoesNotResetUncheckpointedSessionTime() {
        var repo = open(); UUID id = UUID.randomUUID(); repo.join(id, "Player", 1000);
        clock.set(4000); repo.join(id, "Player", 4000);
        writes.remove().run(); assertEquals(3000, saved(id));
        repo.close(); assertEquals(3000, saved(id));
    }

    @Test void intervalBoundsAndDuplicateStartAreRejected() {
        var repo = open();
        assertThrows(IllegalArgumentException.class, () -> repo.startCheckpoints(0));
        assertThrows(IllegalArgumentException.class, () -> repo.startCheckpoints(301));
        repo.startCheckpoints(60);
        assertThrows(IllegalStateException.class, () -> repo.startCheckpoints(60));
        repo.close();
        assertThrows(IllegalStateException.class, () -> repo.startCheckpoints(60));
    }

    @Test void cancellationFailureCannotPreventShutdownFlush() {
        var repo = open(); repo.startCheckpoints(60);
        UUID id = UUID.randomUUID(); repo.join(id, "Player", 1000);
        clock.set(4000);
        doThrow(new IllegalStateException("injected cancellation failure")).when(cancel).run();
        assertDoesNotThrow(repo::close);
        assertEquals(3000, saved(id));
        writes.remove().run(); tick.get().run(); assertTrue(writes.isEmpty());
    }
}
