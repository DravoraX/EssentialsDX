package com.dravorax.essentialsdx.moderation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HistoryArchiveTest {
    @TempDir Path directory;
    final UUID player = UUID.randomUUID(), actor = UUID.randomUUID();
    ModerationRepository open(boolean accept) {
        var plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        var scheduler = mock(PlatformScheduler.class);
        doAnswer(call -> { call.<Runnable>getArgument(accept ? 0 : 1).run(); return null; })
                .when(scheduler).runAsync(any(Runnable.class), any(Runnable.class));
        var repository = new ModerationRepository(plugin, scheduler, "moderation.yml");
        repository.load(); return repository;
    }
    PunishmentRecord record(boolean active) {
        return new PunishmentRecord(UUID.randomUUID(), player, "Target", actor, "Owner", PunishmentType.MUTE,
                "Reason", 0, 1, 0, "", "", active, 0, "");
    }
    @Test void archiveIsDurablePreservesFullHistoryAndActiveEnforcement() throws Exception {
        var inactive = record(false); var active = record(true); UUID operation = UUID.randomUUID();
        try (var repo = open(true)) {
            repo.add(inactive); repo.add(active);
            assertEquals(1, repo.archiveDurably(player, repo.visibleHistory(player), operation, actor, "Owner", "Appeal reviewed").join());
            assertEquals(List.of(active), repo.visibleHistory(player));
            assertEquals(2, repo.history(player).size());
            assertEquals(active, repo.active(player, Set.of(PunishmentType.MUTE), System.currentTimeMillis()).orElseThrow());
            try (var observer = open(true)) {
                assertEquals(List.of(active), observer.visibleHistory(player));
                assertEquals(operation, observer.archiveInfo(inactive.id()).orElseThrow().operationId());
                assertEquals("Appeal reviewed", observer.archiveInfo(inactive.id()).orElseThrow().reason());
            }
        }
        try (var sql = DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("moderation.yml.sqlite")); var statement = sql.createStatement()) {
            assertThrows(java.sql.SQLException.class, () -> statement.executeUpdate("DELETE FROM edx_history_archive"));
            assertThrows(java.sql.SQLException.class, () -> statement.executeUpdate("UPDATE edx_history_archive SET reason='changed'"));
            try (var rows = statement.executeQuery("SELECT COUNT(*) FROM edx_punishment_audit")) { assertTrue(rows.next()); assertEquals(2, rows.getInt(1)); }
        }
    }
    @Test void changedHistoryDeniesWithoutPoisoningStorage() {
        try (var repo = open(true)) {
            repo.add(record(false)); var review = repo.visibleHistory(player); repo.add(record(false));
            assertThrows(java.util.concurrent.CompletionException.class, () -> repo.archiveDurably(player, review, UUID.randomUUID(), actor, "Owner", "Reason").join());
            assertEquals(2, repo.archiveDurably(player, repo.visibleHistory(player), UUID.randomUUID(), actor, "Owner", "Reason").join());
            assertEquals(2, repo.history(player).size()); assertTrue(repo.visibleHistory(player).isEmpty());
        }
    }
    @Test void sqlFailureRollsBackWholeArchiveAndKeepsCacheVisible() throws Exception {
        try (var repo = open(true); var sql = DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("moderation.yml.sqlite")); var statement = sql.createStatement()) {
            repo.add(record(false)); repo.add(record(false));
            statement.execute("CREATE TRIGGER fail_archive BEFORE INSERT ON edx_history_archive WHEN (SELECT COUNT(*) FROM edx_history_archive)>0 BEGIN SELECT RAISE(ABORT,'fault'); END");
            assertThrows(java.util.concurrent.CompletionException.class, () -> repo.archiveDurably(player, repo.visibleHistory(player), UUID.randomUUID(), actor, "Owner", "Reason").join());
            assertEquals(2, repo.visibleHistory(player).size());
            try (var rows = statement.executeQuery("SELECT COUNT(*) FROM edx_history_archive")) { assertTrue(rows.next()); assertEquals(0, rows.getInt(1)); }
            assertThrows(IllegalStateException.class, () -> repo.add(record(false)));
        }
    }
    @Test void shutdownRejectionDoesNotArchive() {
        try (var repo = open(false)) {
            repo.add(record(false));
            assertThrows(java.util.concurrent.CompletionException.class, () -> repo.archiveDurably(player, repo.visibleHistory(player), UUID.randomUUID(), actor, "Owner", "Reason").join());
            assertEquals(1, repo.visibleHistory(player).size());
        }
    }
    @Test void activeOnlyAndReplayDenied() {
        try (var repo = open(true)) {
            repo.add(record(true));
            assertThrows(java.util.concurrent.CompletionException.class, () -> repo.archiveDurably(player, repo.visibleHistory(player), UUID.randomUUID(), actor, "Owner", "Reason").join());
            repo.add(record(false)); var reviewed = repo.visibleHistory(player);
            repo.archiveDurably(player, reviewed, UUID.randomUUID(), actor, "Owner", "Reason").join();
            assertThrows(java.util.concurrent.CompletionException.class, () -> repo.archiveDurably(player, reviewed, UUID.randomUUID(), actor, "Owner", "Reason").join());
        }
    }
    @Test void confirmationNeverAddsUnselectedRecordsThatBecameEligibleLater() {
        try (var repo = open(true)) {
            var selected = record(false); var notSelected = record(false);
            repo.add(selected); repo.add(notSelected);
            assertEquals(1, repo.archiveDurably(player, repo.visibleHistory(player), UUID.randomUUID(), actor,
                    "Owner", "Reviewed selection only", Set.of(selected.id())).join());
            assertEquals(List.of(notSelected), repo.visibleHistory(player));
            assertEquals(2, repo.history(player).size());
        }
    }
    @Test void reviewCapturesOnlyTheExactInactiveIds() {
        var inactive = record(false); var active = record(true);
        var review = new HistoryClearReviews().create(actor, player, 1, "Reason", List.of(active, inactive), 0);
        assertEquals(Set.of(inactive.id()), review.selected());
    }
    @Test void reviewsAreOneUseBoundToActorTargetRevisionAndExpire() {
        var reviews = new HistoryClearReviews();
        var review = reviews.create(actor, player, 1, "Reason", List.of(record(false)), 0);
        assertThrows(ModerationDeniedException.class, () -> reviews.take(UUID.randomUUID(), player, 1, review.token().toString(), 1));
        assertEquals(review, reviews.take(actor, player, 1, review.token().toString(), 1));
        assertThrows(ModerationDeniedException.class, () -> reviews.take(actor, player, 1, review.token().toString(), 1));
        var changed = reviews.create(actor, player, 1, "Reason", List.of(record(false)), 0);
        String token = changed.token().toString();
        assertThrows(ModerationDeniedException.class, () -> reviews.take(actor, player, 2, token, 1));
        var expired = reviews.create(actor, player, 1, "Reason", List.of(record(false)), 0);
        assertThrows(ModerationDeniedException.class, () -> reviews.take(actor, player, 1, expired.token().toString(), 60_000_000_000L));
        var otherTarget = reviews.create(actor, player, 1, "Reason", List.of(record(false)), 0);
        assertThrows(ModerationDeniedException.class, () -> reviews.take(actor, UUID.randomUUID(), 1, otherTarget.token().toString(), 1));
    }
    @Test void reviewCapacityIsBoundedAndExpiredEntriesCanBeReused() {
        var reviews = new HistoryClearReviews();
        for (int i = 0; i < 128; i++) reviews.create(UUID.randomUUID(), player, 1, "Reason", List.of(), 0);
        assertThrows(ModerationDeniedException.class, () -> reviews.create(actor, player, 1, "Reason", List.of(), 1));
        assertNotNull(reviews.create(actor, player, 1, "Reason", List.of(), 60_000_000_000L));
    }
}
