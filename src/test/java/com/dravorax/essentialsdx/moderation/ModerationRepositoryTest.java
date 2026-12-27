package com.dravorax.essentialsdx.moderation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ModerationRepositoryTest {
    @TempDir Path directory;

    private ModerationRepository repository() {
        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        PlatformScheduler scheduler = mock(PlatformScheduler.class);
        // Simulate shutdown rejecting a queued worker; close must still save the dirty data.
        doAnswer(invocation -> { invocation.<Runnable>getArgument(1).run(); return null; })
                .when(scheduler).runAsync(any(Runnable.class), any(Runnable.class));
        ModerationRepository repository = new ModerationRepository(plugin, scheduler, "moderation.yml");
        repository.load();
        return repository;
    }

    @Test
    void immutableIdsRevocationAndReloadKeepPlayerIndexConsistent() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        try (ModerationRepository repository = repository()) {
            var original = record(recordId, second);
            repository.add(original);
            repository.add(original); // exact retry is idempotent, not a second audit event
            assertThrows(IllegalArgumentException.class, () -> repository.add(record(recordId, first)));
            assertTrue(repository.history(first).isEmpty());
            assertEquals(1, repository.history(second).size());
            assertEquals(1, repository.revoke(second, Set.of(PunishmentType.MUTE), "Reviewer", "staff-id", "Appeal", 2));
            assertTrue(repository.active(second, Set.of(PunishmentType.MUTE), 3).isEmpty());
        }
        try (ModerationRepository reloaded = repository()) {
            assertTrue(reloaded.history(first).isEmpty());
            assertEquals(1, reloaded.history(second).size());
            assertEquals("Appeal", reloaded.history(second).getFirst().revocationReason());
            assertTrue(reloaded.active(second, Set.of(PunishmentType.MUTE), 3).isEmpty());
        }
    }

    @Test void committedMutationIsVisibleToNewConnectionBeforeClose() {
        UUID player = UUID.randomUUID();
        try (var first = repository()) {
            var punishment = record(UUID.randomUUID(), player);
            first.add(punishment);
            try (var observer = repository()) { assertEquals(punishment, observer.history(player).getFirst()); }
            first.revoke(player, Set.of(PunishmentType.MUTE), "Reviewer", "staff-id", "Appeal upheld", 2);
            try (var observer = repository()) { assertEquals("Appeal upheld", observer.history(player).getFirst().revocationReason()); }
        }
    }

    @Test void rejectedWorkerDoesNotPublishOrAcknowledgePunishment() {
        try (var repository = repository()) {
            var punishment = record(UUID.randomUUID(), UUID.randomUUID());
            assertThrows(java.util.concurrent.CompletionException.class,
                    () -> repository.addDurably(punishment, null).join());
            assertTrue(repository.history(punishment.playerId()).isEmpty());
        }
    }

    @Test void legacyImportPreservesOriginalAndRevocationAuditCannotBeErased() throws Exception {
        var punishment = record(UUID.randomUUID(), UUID.randomUUID());
        String legacy = PunishmentCodec.encode(java.util.List.of(punishment));
        java.nio.file.Files.writeString(directory.resolve("moderation.yml"), legacy);
        try (var repository = repository()) {
            assertEquals(punishment, repository.history(punishment.playerId()).getFirst());
            repository.revoke(punishment.playerId(), Set.of(PunishmentType.MUTE), "Reviewer", "id", "Corrected", 2);
        }
        assertEquals(legacy, java.nio.file.Files.readString(directory.resolve("moderation.yml")));
        try (var files = java.nio.file.Files.list(directory)) {
            assertTrue(files.anyMatch(p -> p.getFileName().toString().contains(".pre-sqlite-")));
        }
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("moderation.yml.sqlite"));
             var sql = connection.createStatement()) {
            try (var rows = sql.executeQuery("SELECT COUNT(*) FROM edx_punishment_audit")) { assertTrue(rows.next()); assertEquals(2, rows.getInt(1)); }
            assertThrows(java.sql.SQLException.class, () -> sql.executeUpdate("DELETE FROM edx_punishment_audit"));
            assertThrows(java.sql.SQLException.class, () -> sql.executeUpdate("UPDATE edx_punishment_audit SET action='HIDDEN'"));
        }
    }

    @Test void failedCommitDoesNotPublishAndPausesFurtherWrites() throws Exception {
        try (var repository = repository();
             var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("moderation.yml.sqlite"));
             var sql = connection.createStatement()) {
            sql.execute("CREATE TRIGGER reject_test BEFORE INSERT ON edx_punishment_audit BEGIN SELECT RAISE(ABORT, 'disk fault simulation'); END");
            var punishment = record(UUID.randomUUID(), UUID.randomUUID());
            assertThrows(IllegalStateException.class, () -> repository.add(punishment));
            assertTrue(repository.history(punishment.playerId()).isEmpty());
            sql.execute("DROP TRIGGER reject_test");
            assertThrows(IllegalStateException.class, () -> repository.add(punishment));
            try (var rows = sql.executeQuery("SELECT COUNT(*) FROM edx_punishments")) { assertTrue(rows.next()); assertEquals(0, rows.getInt(1)); }
        }
    }

    @Test void corruptLegacyDoesNotBecomeAnEmptyHistory() throws Exception {
        String invalid = "records: [broken";
        java.nio.file.Files.writeString(directory.resolve("moderation.yml"), invalid);
        assertThrows(IllegalStateException.class, this::repository);
        assertEquals(invalid, java.nio.file.Files.readString(directory.resolve("moderation.yml")));
    }

    @Test void anInitializedEmptyDatabaseNeverReimportsLaterLegacyEdits() throws Exception {
        java.nio.file.Files.writeString(directory.resolve("moderation.yml"), "records: {}\n");
        try (var repository = repository()) { assertEquals(0, repository.activeCount()); }
        var late = record(UUID.randomUUID(), UUID.randomUUID());
        java.nio.file.Files.writeString(directory.resolve("moderation.yml"), PunishmentCodec.encode(java.util.List.of(late)));
        try (var repository = repository()) { assertTrue(repository.history(late.playerId()).isEmpty()); }
    }

    private PunishmentRecord record(UUID id, UUID player) {
        return new PunishmentRecord(id, player, "Target", UUID.randomUUID(), "Staff", PunishmentType.MUTE,
                "Spam", 0, 1, 0, "", "", true, 0, "");
    }
}
