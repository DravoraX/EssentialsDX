package com.dravorax.essentialsdx.user;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.PlayerSpeedRepository.Mode;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlayerSpeedRepositoryTest {
    @TempDir Path root;
    final PlatformScheduler scheduler = mock(PlatformScheduler.class);
    final Queue<Runnable> writes = new ArrayDeque<>();
    final UUID player = UUID.randomUUID();
    PlayerSpeedRepositoryTest() {
        doAnswer(call -> { writes.add(call.getArgument(0)); return null; }).when(scheduler).runAsync(any(), any());
    }
    PlayerSpeedRepository open() throws SQLException { return new PlayerSpeedRepository(root.resolve("speeds.sqlite"), scheduler); }

    @Test void commitBeforePublicationAndIndependentModesSurviveReopen() throws Exception {
        try (var store = open()) {
            var first = store.change(player, Mode.WALK, 4);
            assertFalse(first.isDone()); assertTrue(store.find(player).isEmpty());
            writes.remove().run(); assertEquals(new PlayerSpeedRepository.Speeds(4, null), first.join());
            var second = store.change(player, Mode.FLY, 3);
            assertEquals(4, store.find(player).orElseThrow().walk());
            writes.remove().run(); assertEquals(new PlayerSpeedRepository.Speeds(4, 3), second.join());
        }
        try (var store = open()) { assertEquals(new PlayerSpeedRepository.Speeds(4, 3), store.find(player).orElseThrow()); }
    }

    @Test void resettingOneModePreservesOtherAndResettingBothDeletesRow() throws Exception {
        try (var store = open()) {
            store.change(player, Mode.WALK, 5); writes.remove().run();
            store.change(player, Mode.FLY, 7); writes.remove().run();
            var reset = store.change(player, Mode.WALK, null); writes.remove().run();
            assertEquals(new PlayerSpeedRepository.Speeds(null, 7), reset.join());
            store.change(player, Mode.FLY, null); writes.remove().run(); assertTrue(store.find(player).isEmpty());
        }
        try (var store = open()) { assertTrue(store.find(player).isEmpty()); }
    }

    @Test void admissionIsBoundedAndInvalidLevelsNeverQueue() throws Exception {
        try (var store = open()) {
            assertThrows(IllegalArgumentException.class, () -> store.change(player, Mode.WALK, 0));
            assertThrows(IllegalArgumentException.class, () -> store.change(player, Mode.FLY, 11));
            var first = store.change(player, Mode.WALK, 1);
            assertTrue(store.change(UUID.randomUUID(), Mode.WALK, 2).isCompletedExceptionally());
            assertEquals(1, writes.size()); writes.remove().run(); assertEquals(1, first.join().walk());
            var next = store.change(player, Mode.FLY, 10); writes.remove().run(); assertEquals(10, next.join().fly());
        }
    }

    @Test void schedulerRejectionReleasesAdmissionWithoutChangingCache() throws Exception {
        try (var store = open()) {
            doAnswer(call -> { call.<Runnable>getArgument(1).run();
                throw new java.util.concurrent.RejectedExecutionException(); }).when(scheduler).runAsync(any(), any());
            assertTrue(store.change(player, Mode.WALK, 4).isCompletedExceptionally());
            assertTrue(store.find(player).isEmpty());
            doAnswer(call -> { writes.add(call.getArgument(0)); return null; }).when(scheduler).runAsync(any(), any());
            var retry = store.change(player, Mode.WALK, 2); writes.remove().run(); assertEquals(2, retry.join().walk());
        }
    }

    @Test void closeBeforeWorkerStartsSettlesFutureAndDoesNotPersist() throws Exception {
        var store = open(); var save = store.change(player, Mode.WALK, 8); store.close();
        writes.remove().run(); assertTrue(save.isCompletedExceptionally());
        assertTrue(store.change(player, Mode.WALK, 2).isCompletedExceptionally());
        try (var reopened = open()) { assertTrue(reopened.find(player).isEmpty()); }
    }

    @Test void exclusiveOwnershipAndConstructorFailureReleaseResources() throws Exception {
        try (var store = open()) { assertTrue(store.find(player).isEmpty()); assertThrows(SQLException.class, this::open); }
        try (var store = open()) { assertTrue(store.find(player).isEmpty()); }
        sql("UPDATE speed_metadata SET value='2' WHERE key='schema_version'");
        assertThrows(SQLException.class, this::open);
        sql("UPDATE speed_metadata SET value='1' WHERE key='schema_version'");
        try (var store = open()) { assertTrue(store.find(player).isEmpty()); }
    }

    @Test void rejectedSqlMutationDoesNotPublishAndCanBeRetried() throws Exception {
        try (var store = open()) {
            sql("CREATE TRIGGER reject_speed BEFORE INSERT ON player_speeds BEGIN SELECT RAISE(ABORT,'test rejection'); END");
            var failed = store.change(player, Mode.WALK, 3); writes.remove().run();
            assertTrue(failed.isCompletedExceptionally()); assertTrue(store.find(player).isEmpty());
            sql("DROP TRIGGER reject_speed");
            var retry = store.change(player, Mode.WALK, 3); writes.remove().run(); assertEquals(3, retry.join().walk());
        }
        try (var store = open()) { assertEquals(3, store.find(player).orElseThrow().walk()); }
    }

    @Test void corruptSavedLevelsFailClosedRatherThanResettingPlayerData() throws Exception {
        try (var store = open()) { store.change(player, Mode.WALK, 4); writes.remove().run(); }
        sql("PRAGMA ignore_check_constraints=ON", "UPDATE player_speeds SET walk=100");
        assertThrows(SQLException.class, this::open);
        sql("UPDATE player_speeds SET walk=4");
        try (var store = open()) { assertEquals(4, store.find(player).orElseThrow().walk()); }
    }

    @Test void missingDatabaseWithRecoveryWalIsNotInitializedEmpty() throws Exception {
        java.nio.file.Files.writeString(root.resolve("speeds.sqlite-wal"), "recovery fixture");
        assertThrows(SQLException.class, this::open);
        assertFalse(java.nio.file.Files.exists(root.resolve("speeds.sqlite")));
    }

    @Test void noncanonicalIdentityCannotCreateDuplicateRowsOnNextSave() throws Exception {
        try (var store = open()) { store.change(player, Mode.WALK, 4); writes.remove().run(); }
        sql("UPDATE player_speeds SET player='1-1-1-1-1'");
        assertThrows(SQLException.class, this::open);
        sql("UPDATE player_speeds SET player='" + player + "'");
        try (var store = open()) { assertEquals(4, store.find(player).orElseThrow().walk()); }
    }

    @Test void deferredRegionalLoadCannotOverwriteANewerCommittedSpeed() {
        var shared = mock(PlayerSpeedRepository.SharedStore.class);
        var load = new CompletableFuture<PlayerSpeedRepository.Speeds>();
        var write = new CompletableFuture<PlayerSpeedRepository.Speeds>();
        when(shared.load(player)).thenReturn(load);
        when(shared.change(player, Mode.WALK, 7)).thenReturn(write);
        try (var repository = new PlayerSpeedRepository(scheduler, shared)) {
            var loading = repository.refresh(player);
            assertSame(loading, repository.refresh(player));
            var saving = repository.change(player, Mode.WALK, 7);
            assertTrue(repository.find(player).isEmpty());
            write.complete(new PlayerSpeedRepository.Speeds(7, 2));
            assertEquals(7, saving.join().walk());
            load.complete(new PlayerSpeedRepository.Speeds(3, 2));
            assertEquals(7, loading.join().walk());
            assertEquals(7, repository.find(player).orElseThrow().walk());
            assertTrue(writes.isEmpty(), "Shared storage owns its scheduling");
        }
    }

    @Test void retiredRegionalSessionCannotPublishItsOldLoad() {
        var shared = mock(PlayerSpeedRepository.SharedStore.class);
        var retired = new CompletableFuture<PlayerSpeedRepository.Speeds>();
        when(shared.load(player)).thenReturn(retired, CompletableFuture.completedFuture(new PlayerSpeedRepository.Speeds(4, 5)));
        try (var repository = new PlayerSpeedRepository(scheduler, shared)) {
            var old = repository.refresh(player);
            repository.retire(player);
            assertTrue(old.isCompletedExceptionally());
            assertEquals(new PlayerSpeedRepository.Speeds(4, 5), repository.refresh(player).join());
            retired.complete(new PlayerSpeedRepository.Speeds(1, 2));
            assertEquals(new PlayerSpeedRepository.Speeds(4, 5), repository.find(player).orElseThrow());
        }
    }

    private void sql(String... statements) throws SQLException {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + root.resolve("speeds.sqlite"));
             var statement = connection.createStatement()) {
            for (String sql : statements) statement.execute(sql);
        }
    }
}
