package com.dravorax.essentialsdx.kits.storage;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KitLedgerTest {
    @TempDir Path temporary;
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static KitLedger.Payload item(int slot) { return new KitLedger.Payload(slot, new byte[] {1, 2, 3}); }
    private KitLedger ledger() throws SQLException { return new KitLedger(temporary.resolve("kits.sqlite")); }

    @Test void nativeReceiptCleanupRequiresMatchingTerminalOperationAndOwner() throws Exception {
        try (var ledger = ledger()) {
            grant(ledger, PLAYER, "warrior", List.of(item(0), item(40)), 100);
            var complete = ledger.reserveDelivery(PLAYER, 1).orElseThrow();
            ledger.finishDelivery(complete.id(), List.of());
            var pending = ledger.reserveDelivery(PLAYER, 1).orElseThrow();
            ledger.markReview(pending.id(), "No verified native file");
            String upgrade = ledger.prepareUpgrade(PLAYER, "archer", 1, 2, 100);
            ledger.commitUpgrade(upgrade);
            String other = ledger.prepareUpgrade(OTHER, "archer", 1, 2, 100);
            ledger.commitUpgrade(other);
            String discarded = ledger.prepareUpgrade(PLAYER, "mage", 1, 2, 100);
            ledger.markReview(discarded, "Manual inspection pending");
            ledger.discardReview(discarded, "owner", "Inspected the native files");
            var completedDelivery = nativeReceipt(complete.id(), KitLedger.Kind.DELIVERY);
            var completedUpgrade = nativeReceipt(upgrade, KitLedger.Kind.UPGRADE);
            var inspectedUpgrade = nativeReceipt(discarded, KitLedger.Kind.UPGRADE);
            var candidates = List.of(completedDelivery, completedUpgrade, inspectedUpgrade,
                    nativeReceipt(complete.id(), KitLedger.Kind.UPGRADE),
                    nativeReceipt(upgrade, KitLedger.Kind.DELIVERY),
                    nativeReceipt(pending.id(), KitLedger.Kind.DELIVERY),
                    nativeReceipt(other, KitLedger.Kind.UPGRADE),
                    new KitLedger.NativeReceipt(UUID.randomUUID(), KitLedger.Kind.DELIVERY));
            assertEquals(java.util.Set.of(completedDelivery, completedUpgrade, inspectedUpgrade),
                    ledger.terminalNativeReceipts(PLAYER, candidates));
            ledger.pruneCompletedBefore(Long.MAX_VALUE);
            assertEquals(java.util.Set.of(inspectedUpgrade), ledger.terminalNativeReceipts(PLAYER, candidates));
            assertThrows(IllegalArgumentException.class, () -> ledger.terminalNativeReceipts(PLAYER,
                    java.util.Collections.nCopies(KitLedger.MAX_NATIVE_RECEIPTS_PER_CHECK + 1, completedUpgrade)));
        }
    }

    private static KitLedger.NativeReceipt nativeReceipt(String id, KitLedger.Kind kind) {
        return new KitLedger.NativeReceipt(UUID.fromString(id), kind);
    }

    @Test void committedGrantSurvivesRestartWithExactSlotsAndPayloads() throws Exception {
        var expected = List.of(item(0), item(36), item(40));
        try (var ledger = ledger()) {
            String id = ledger.prepareGrant(PLAYER, "warrior", 100, 500, expected, 100);
            assertEquals(0, ledger.queuedCount(PLAYER));
            ledger.commitPrepared(id); ledger.commitPrepared(id);
            assertEquals(3, ledger.queuedCount(PLAYER));
        }
        try (var ledger = ledger()) {
            assertEquals(600, ledger.cooldownUntil(PLAYER, "warrior"));
            var delivery = ledger.reserveDelivery(PLAYER, 41).orElseThrow();
            assertPayloads(expected, delivery.items());
            ledger.finishDelivery(delivery.id(), List.of());
            ledger.finishDelivery(delivery.id(), List.of());
            assertEquals(0, ledger.queuedCount(PLAYER));
        }
    }

    @Test void claimLimitOnlyCountsConfirmedGrantsAndSurvivesPruningAndRestart() throws Exception {
        var items = List.of(item(0));
        try (var ledger = ledger()) {
            var cancelled = ledger.prepareGrant(PLAYER, "warrior", 100, 0, items, 100, List.of(), 1);
            ledger.cancelPrepared(cancelled);
            var confirmed = ledger.prepareGrant(PLAYER, "warrior", 101, 0, items, 100, List.of(), 1);
            ledger.commitPrepared(confirmed);
            ledger.commitPrepared(confirmed);
            var delivery = ledger.reserveDelivery(PLAYER, 41).orElseThrow();
            ledger.finishDelivery(delivery.id(), List.of());
            ledger.pruneCompletedBefore(200);
        }
        try (var ledger = ledger()) {
            assertReason(KitLedger.Reason.CLAIM_LIMIT,
                    () -> ledger.prepareGrant(PLAYER, "warrior", 201, 0, items, 100, List.of(), 1));
            var increased = ledger.prepareGrant(PLAYER, "warrior", 202, 0, items, 100, List.of(), 2);
            ledger.cancelPrepared(increased);
            assertDoesNotThrow(() -> ledger.prepareGrant(OTHER, "warrior", 202, 0, items, 100, List.of(), 1));
        }
    }

    @Test void cooldownAndCapacityReservationAreAtomicAndCancellationRestoresState() throws Exception {
        try (var ledger = ledger()) {
            String first = ledger.prepareGrant(PLAYER, "warrior", 100, 500, List.of(item(0)), 1);
            assertReason(KitLedger.Reason.BUSY, () -> ledger.prepareGrant(PLAYER, "warrior", 100, 0, List.of(item(0)), 1));
            assertReason(KitLedger.Reason.CAPACITY, () -> ledger.prepareGrant(PLAYER, "archer", 100, 0, List.of(item(0)), 1));
            assertEquals(0, ledger.cooldownUntil(PLAYER, "archer"));
            ledger.cancelPrepared(first); ledger.cancelPrepared(first);
            assertEquals(0, ledger.cooldownUntil(PLAYER, "warrior"));
            String second = ledger.prepareGrant(PLAYER, "warrior", 101, 500, List.of(item(0)), 1);
            ledger.commitPrepared(second);
            assertReason(KitLedger.Reason.COOLDOWN, () -> ledger.prepareGrant(PLAYER, "warrior", 600, 0, List.of(item(0)), 10));
            assertDoesNotThrow(() -> ledger.prepareGrant(PLAYER, "warrior", 601, 0, List.of(item(0)), 10));
        }
    }

    @Test void pendingGrantAfterCrashRequiresReviewAndNeverAutomaticallyDelivers() throws Exception {
        String id;
        try (var ledger = ledger()) {
            id = ledger.prepareGrant(PLAYER, "warrior", 100, 500, List.of(item(40)), 2);
            ledger.annotate(id, "Currency=Vault; amount=25.00; provider=TestEconomy");
        }
        try (var ledger = ledger()) {
            assertEquals(0, ledger.queuedCount(PLAYER));
            assertTrue(ledger.reserveDelivery(PLAYER, 41).isEmpty());
            assertEquals(600, ledger.cooldownUntil(PLAYER, "warrior"));
            var review = ledger.reviews(PLAYER, 10).getFirst();
            assertEquals(id, review.id()); assertEquals(KitLedger.Kind.GRANT, review.kind());
            assertTrue(review.reason().contains("amount=25.00")); assertTrue(review.reason().contains("Restart"));
            assertPayloads(List.of(item(40)), ledger.reviewItems(id));
            assertReason(KitLedger.Reason.BUSY, () -> ledger.prepareGrant(PLAYER, "warrior", 1000, 0, List.of(item(0)), 2));
            assertReason(KitLedger.Reason.STATE, () -> ledger.commitPrepared(id));
        }
    }

    @Test void interruptedDeliveryDoesNotDuplicateQueuedItems() throws Exception {
        String deliveryId;
        try (var ledger = ledger()) {
            grant(ledger, PLAYER, "warrior", List.of(item(0), item(36), item(40)), 100);
            deliveryId = ledger.reserveDelivery(PLAYER, 2).orElseThrow().id();
            assertEquals(1, ledger.queuedCount(PLAYER));
        }
        try (var ledger = ledger()) {
            assertEquals(1, ledger.queuedCount(PLAYER));
            assertEquals(2, ledger.snapshot(PLAYER).reviewItems());
            assertEquals(deliveryId, ledger.reviews(PLAYER, 10).getFirst().id());
            var remaining = ledger.reserveDelivery(PLAYER, 41).orElseThrow();
            assertPayloads(List.of(item(40)), remaining.items());
            assertReason(KitLedger.Reason.STATE, () -> ledger.finishDelivery(deliveryId, List.of(item(0))));
        }
    }

    @Test void deliveryLeftoversStayOrderedAndSupportRepeatedArmorSlots() throws Exception {
        try (var ledger = ledger()) {
            grant(ledger, PLAYER, "warrior", List.of(item(36), item(40)), 100);
            grant(ledger, PLAYER, "archer", List.of(item(36)), 100);
            var delivery = ledger.reserveDelivery(PLAYER, 41).orElseThrow();
            assertEquals(List.of(36, 40, 36), delivery.items().stream().map(KitLedger.Payload::slot).toList());
            ledger.finishDelivery(delivery.id(), List.of(item(36), item(36)));
            var again = ledger.reserveDelivery(PLAYER, 41).orElseThrow();
            assertEquals(List.of(36, 36), again.items().stream().map(KitLedger.Payload::slot).toList());
        }
    }

    @Test void partiallyConsumedCompressedItemCanHaveSlightlyLargerPayload() throws Exception {
        try (var ledger = ledger()) {
            grant(ledger, PLAYER, "warrior", List.of(item(0)), 1);
            var delivery = ledger.reserveDelivery(PLAYER, 41).orElseThrow();
            ledger.finishDelivery(delivery.id(), List.of(new KitLedger.Payload(0, new byte[] {1, 2, 3, 4})));
            assertEquals(1, ledger.queuedCount(PLAYER));
        }
    }

    @Test void deliveryCannotIncreaseStackCountAndRejectedCompletionRollsBack() throws Exception {
        try (var ledger = ledger()) {
            grant(ledger, PLAYER, "warrior", List.of(item(0)), 1);
            var delivery = ledger.reserveDelivery(PLAYER, 41).orElseThrow();
            assertReason(KitLedger.Reason.CAPACITY, () -> ledger.finishDelivery(delivery.id(), List.of(item(0), item(1))));
            ledger.finishDelivery(delivery.id(), delivery.items());
            assertEquals(1, ledger.queuedCount(PLAYER));
        }
    }

    @Test void inFlightItemsStillReserveCapacityAndCannotBeDeliveredTwice() throws Exception {
        try (var ledger = ledger()) {
            grant(ledger, PLAYER, "warrior", List.of(item(0)), 1);
            var delivery = ledger.reserveDelivery(PLAYER, 1).orElseThrow();
            assertReason(KitLedger.Reason.BUSY, () -> ledger.reserveDelivery(PLAYER, 1));
            assertReason(KitLedger.Reason.CAPACITY, () -> ledger.prepareGrant(PLAYER, "archer", 100, 0, List.of(item(0)), 1));
            ledger.cancelDelivery(delivery.id()); ledger.cancelDelivery(delivery.id());
            assertEquals(1, ledger.queuedCount(PLAYER));
            assertReason(KitLedger.Reason.STATE, () -> ledger.finishDelivery(delivery.id(), List.of()));
        }
    }

    @Test void onlineReviewRetainsMetadataAndAuditedDiscardNeverReplaysOrRefunds() throws Exception {
        String id;
        try (var ledger = ledger()) {
            id = ledger.prepareGrant(PLAYER, "warrior", 100, 500, List.of(item(0)), 1);
            ledger.annotate(id, "Currency=EXP; amount=50; tier=1");
            ledger.markReview(id, "Provider failed after unknown debit outcome");
            ledger.markReview(id, "Second notification");
            assertTrue(ledger.reviews(PLAYER, 10).getFirst().reason().contains("amount=50"));
            assertEquals(1, ledger.snapshot(PLAYER).reviewItems());
            ledger.discardReview(id, "owner-uuid", "Confirmed original payment was refunded externally");
            assertTrue(ledger.reviews(PLAYER, 10).isEmpty());
            assertEquals(0, ledger.queuedCount(PLAYER));
            assertEquals(600, ledger.cooldownUntil(PLAYER, "warrior"));
            assertReason(KitLedger.Reason.STATE, () -> ledger.discardReview(id, "owner", "again"));
        }
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + temporary.resolve("kits.sqlite"));
             var statement = connection.prepareStatement("SELECT status,resolved_by,note FROM kit_operations WHERE id=?")) {
            statement.setString(1, id);
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next()); assertEquals("DISCARDED", rows.getString(1));
                assertEquals("owner-uuid", rows.getString(2));
                assertTrue(rows.getString(3).contains("amount=50")); assertTrue(rows.getString(3).contains("refunded externally"));
            }
        }
    }

    @Test void upgradeIsCompareAndSetAndCommitIsIdempotent() throws Exception {
        try (var ledger = ledger()) {
            assertEquals(1, ledger.tier(PLAYER, "warrior"));
            String upgrade = ledger.prepareUpgrade(PLAYER, "warrior", 1, 2, 100);
            assertEquals(1, ledger.tier(PLAYER, "warrior"));
            assertReason(KitLedger.Reason.BUSY, () -> ledger.prepareUpgrade(PLAYER, "warrior", 1, 2, 101));
            assertReason(KitLedger.Reason.BUSY, () -> ledger.prepareGrant(PLAYER, "warrior", 101, 0, List.of(item(0)), 1));
            ledger.commitUpgrade(upgrade); ledger.commitUpgrade(upgrade);
            assertEquals(2, ledger.tier(PLAYER, "warrior"));
            assertReason(KitLedger.Reason.TIER, () -> ledger.prepareUpgrade(PLAYER, "warrior", 1, 2, 200));
            String cancelled = ledger.prepareUpgrade(PLAYER, "warrior", 2, 3, 200);
            ledger.cancelUpgrade(cancelled); ledger.cancelUpgrade(cancelled);
            assertEquals(2, ledger.tier(PLAYER, "warrior"));
            assertEquals(2, ledger.snapshot(PLAYER).tiers().get("warrior"));
        }
    }

    @Test void interruptedUpgradeRequiresReviewAndDoesNotGuessCurrencyOutcome() throws Exception {
        String id;
        try (var ledger = ledger()) {
            id = ledger.prepareUpgrade(PLAYER, "warrior", 1, 2, 100);
            ledger.annotate(id, "Currency=Vault; amount=50; provider=Test; next-tier=2");
        }
        try (var ledger = ledger()) {
            assertEquals(1, ledger.tier(PLAYER, "warrior"));
            assertEquals(0, ledger.reviews(PLAYER, 10).getFirst().itemCount());
            assertEquals(KitLedger.Kind.UPGRADE, ledger.reviews(PLAYER, 10).getFirst().kind());
            assertReason(KitLedger.Reason.STATE, () -> ledger.commitUpgrade(id));
            assertReason(KitLedger.Reason.BUSY, () -> ledger.prepareUpgrade(PLAYER, "warrior", 1, 2, 200));
        }
    }

    @Test void byteArraysAreDefensivelyCopiedOnBothBoundaries() throws Exception {
        byte[] bytes = {1, 2, 3};
        var payload = new KitLedger.Payload(0, bytes); bytes[0] = 99;
        payload.bytes()[1] = 99;
        assertArrayEquals(new byte[] {1, 2, 3}, payload.bytes());
        try (var ledger = ledger()) {
            grant(ledger, PLAYER, "warrior", List.of(payload), 1);
            var delivery = ledger.reserveDelivery(PLAYER, 1).orElseThrow();
            delivery.items().getFirst().bytes()[0] = 55;
            assertArrayEquals(new byte[] {1, 2, 3}, delivery.items().getFirst().bytes());
            assertThrows(UnsupportedOperationException.class, () -> delivery.items().clear());
        }
    }

    @Test void invalidBoundsRejectBeforeChangingAnyState() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> new KitLedger.Payload(41, new byte[] {1}));
        assertThrows(IllegalArgumentException.class, () -> new KitLedger.Payload(-1, new byte[] {1}));
        assertThrows(IllegalArgumentException.class, () -> new KitLedger.Payload(0, new byte[0]));
        assertThrows(IllegalArgumentException.class, () -> new KitLedger.Payload(0, new byte[KitLedger.MAX_ITEM_BYTES + 1]));
        try (var ledger = ledger()) {
            assertThrows(IllegalArgumentException.class, () -> ledger.prepareGrant(PLAYER, "../x", 100, 0, List.of(item(0)), 10));
            assertThrows(IllegalArgumentException.class, () -> ledger.prepareGrant(PLAYER, "warrior", -1, 0, List.of(item(0)), 10));
            assertThrows(IllegalArgumentException.class, () -> ledger.prepareGrant(PLAYER, "warrior", Long.MAX_VALUE, 1, List.of(item(0)), 10));
            assertThrows(IllegalArgumentException.class, () -> ledger.prepareGrant(PLAYER, "warrior", 100, 0, List.of(item(0)), 2001));
            assertThrows(IllegalArgumentException.class, () -> ledger.prepareGrant(PLAYER, "warrior", 100, 0, List.of(item(0), item(0)), 10));
            assertThrows(IllegalArgumentException.class, () -> ledger.prepareGrant(PLAYER, "warrior", 100, 0, List.of(), 10));
            assertThrows(IllegalArgumentException.class, () -> ledger.prepareUpgrade(PLAYER, "warrior", 1, 3, 100));
            assertThrows(IllegalArgumentException.class, () -> ledger.prepareUpgrade(PLAYER, "warrior", 1000, 1001, 100));
            assertEquals(0, ledger.cooldownUntil(PLAYER, "warrior"));
            assertTrue(ledger.snapshot(PLAYER).tiers().isEmpty());
        }
    }

    @Test void perGrantAndPerPlayerByteLimitsAreEnforcedWithoutPartialInsert() throws Exception {
        var bulky = new ArrayList<KitLedger.Payload>();
        for (int slot = 0; slot < 17; slot++) bulky.add(new KitLedger.Payload(slot, new byte[KitLedger.MAX_ITEM_BYTES]));
        try (var ledger = ledger()) {
            assertThrows(IllegalArgumentException.class, () -> ledger.prepareGrant(PLAYER, "oversize", 100, 0, bulky, 2000));
            bulky.removeLast(); // exactly four MiB per grant
            for (int i = 0; i < 4; i++) grant(ledger, PLAYER, "kit" + i, bulky, 2000);
            assertEquals(64, ledger.queuedCount(PLAYER));
            assertReason(KitLedger.Reason.CAPACITY, () -> ledger.prepareGrant(PLAYER, "tiny", 100, 0, List.of(item(0)), 2000));
            assertEquals(0, ledger.cooldownUntil(PLAYER, "tiny"));
            assertEquals(64, ledger.queuedCount(PLAYER));
        }
    }

    @Test void concurrentClaimsCannotExceedOneCapacityReservation() throws Exception {
        try (var ledger = ledger(); var executor = Executors.newFixedThreadPool(8)) {
            var gate = new CountDownLatch(1);
            var outcomes = new ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int i = 0; i < 16; i++) {
                final String name = "kit" + i;
                outcomes.add(executor.submit(() -> {
                    gate.await();
                    try { grant(ledger, PLAYER, name, List.of(item(0)), 1); return true; }
                    catch (KitLedger.RejectedException expected) { assertEquals(KitLedger.Reason.CAPACITY, expected.reason()); return false; }
                }));
            }
            gate.countDown(); int succeeded = 0;
            for (var result : outcomes) if (result.get(15, TimeUnit.SECONDS)) succeeded++;
            assertEquals(1, succeeded); assertEquals(1, ledger.queuedCount(PLAYER));
        }
    }

    @Test void concurrentDeliveriesReserveOneBatchOnly() throws Exception {
        try (var ledger = ledger(); var executor = Executors.newFixedThreadPool(4)) {
            grant(ledger, PLAYER, "warrior", List.of(item(0), item(1)), 2);
            var gate = new CountDownLatch(1);
            var results = new ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int i = 0; i < 4; i++) results.add(executor.submit(() -> {
                gate.await();
                try { return ledger.reserveDelivery(PLAYER, 1).isPresent(); }
                catch (KitLedger.RejectedException expected) { assertEquals(KitLedger.Reason.BUSY, expected.reason()); return false; }
            }));
            gate.countDown(); int succeeded = 0;
            for (var result : results) if (result.get(15, TimeUnit.SECONDS)) succeeded++;
            assertEquals(1, succeeded); assertEquals(1, ledger.queuedCount(PLAYER));
        }
    }

    @Test void playerQueuesAndSnapshotsAreIsolated() throws Exception {
        try (var ledger = ledger()) {
            grant(ledger, PLAYER, "warrior", List.of(item(0), item(40)), 10);
            grant(ledger, OTHER, "archer", List.of(item(36)), 10);
            var snapshot = ledger.snapshot(PLAYER);
            assertEquals(2, snapshot.queuedItems()); assertEquals(0, snapshot.reviewItems());
            assertEquals(1, snapshot.tiers().size()); assertTrue(snapshot.tiers().containsKey("warrior"));
            assertFalse(snapshot.tiers().containsKey("archer"));
            assertPayloads(List.of(item(36)), ledger.reserveDelivery(OTHER, 41).orElseThrow().items());
        }
    }

    @Test void incompatibleOperationCallsFailClosed() throws Exception {
        try (var ledger = ledger()) {
            String grant = ledger.prepareGrant(PLAYER, "warrior", 100, 0, List.of(item(0)), 10);
            assertReason(KitLedger.Reason.STATE, () -> ledger.commitUpgrade(grant));
            assertReason(KitLedger.Reason.STATE, () -> ledger.finishDelivery(grant, List.of()));
            assertReason(KitLedger.Reason.STATE, () -> ledger.commitPrepared("missing"));
            ledger.commitPrepared(grant);
            assertReason(KitLedger.Reason.STATE, () -> ledger.cancelPrepared(grant));
            assertReason(KitLedger.Reason.STATE, () -> ledger.markReview(grant, "Cannot undo committed state"));
            assertReason(KitLedger.Reason.STATE, () -> ledger.annotate(grant, "Too late"));
        }
    }

    @Test void secondOpenerCannotQuarantineLiveWorkAndClosedLedgerCanReopen() throws Exception {
        try (var ledger = ledger()) {
            String id = ledger.prepareGrant(PLAYER, "warrior", 100, 0, List.of(item(0)), 1);
            assertThrows(SQLException.class, this::ledger);
            ledger.commitPrepared(id); assertEquals(1, ledger.queuedCount(PLAYER));
        }
        try (var ledger = ledger()) { assertEquals(1, ledger.queuedCount(PLAYER)); }
    }

    @Test void closeIsIdempotentAndFurtherCallsFailClearly() throws Exception {
        var ledger = ledger(); ledger.close(); ledger.close();
        assertThrows(SQLException.class, () -> ledger.queuedCount(PLAYER));
        assertThrows(SQLException.class, () -> ledger.reserveDelivery(PLAYER, 1));
    }

    @Test void pruningNeverDeletesQueuedItemsOrUnresolvedReview() throws Exception {
        try (var ledger = ledger()) {
            String queued = ledger.prepareGrant(PLAYER, "warrior", 100, 0, List.of(item(0)), 10);
            ledger.commitPrepared(queued);
            String cancelled = ledger.prepareGrant(PLAYER, "archer", 100, 0, List.of(item(0)), 10);
            ledger.cancelPrepared(cancelled);
            String review = ledger.prepareUpgrade(PLAYER, "warrior", 1, 2, 100);
            ledger.markReview(review, "Unknown external debit outcome");
            assertEquals(1, ledger.pruneCompletedBefore(200));
            assertEquals(1, ledger.queuedCount(PLAYER)); assertEquals(1, ledger.reviews(PLAYER, 10).size());
            assertReason(KitLedger.Reason.STATE, () -> ledger.cancelPrepared(cancelled));
            var delivery = ledger.reserveDelivery(PLAYER, 1).orElseThrow();
            ledger.finishDelivery(delivery.id(), List.of());
            assertEquals(2, ledger.pruneCompletedBefore(Long.MAX_VALUE));
            assertEquals(1, ledger.reviews(PLAYER, 10).size());
        }
    }

    @Test void sqliteFailureRollsBackPartialItemsCooldownAndOperationTogether() throws Exception {
        try (var ledger = ledger()) {
            try (var connection = DriverManager.getConnection("jdbc:sqlite:" + temporary.resolve("kits.sqlite"));
                 var statement = connection.createStatement()) {
                statement.execute("CREATE TRIGGER fail_offhand BEFORE INSERT ON kit_items WHEN NEW.slot=40"
                        + " BEGIN SELECT RAISE(ABORT,'simulated storage failure'); END");
            }
            assertThrows(SQLException.class, () -> ledger.prepareGrant(PLAYER, "warrior", 100, 500, List.of(item(0), item(40)), 2));
            assertEquals(0, ledger.queuedCount(PLAYER));
            assertEquals(0, ledger.cooldownUntil(PLAYER, "warrior"));
            assertTrue(ledger.snapshot(PLAYER).tiers().isEmpty());
            assertDoesNotThrow(() -> grant(ledger, PLAYER, "warrior", List.of(item(0)), 1));
        }
    }

    @Test void failedRollbackClosesConnectionWithoutAccidentallyCommittingPartialWork() throws Exception {
        try (var ledger = ledger()) {
            var field = KitLedger.class.getDeclaredField("connection"); field.setAccessible(true);
            var spy = org.mockito.Mockito.spy((java.sql.Connection) field.get(ledger));
            field.set(ledger, spy);
            org.mockito.Mockito.doThrow(new SQLException("simulated commit failure")).when(spy).commit();
            org.mockito.Mockito.doThrow(new SQLException("simulated rollback failure")).when(spy).rollback();
            SQLException failure = assertThrows(SQLException.class,
                    () -> ledger.prepareGrant(PLAYER, "warrior", 100, 500, List.of(item(0)), 1));
            assertTrue(failure.getMessage().contains("commit failure"));
            assertEquals(1, failure.getSuppressed().length);
            org.mockito.Mockito.verify(spy, org.mockito.Mockito.never()).setAutoCommit(true);
            org.mockito.Mockito.verify(spy).close();
            assertThrows(SQLException.class, () -> ledger.queuedCount(PLAYER));
        }
        try (var ledger = ledger()) {
            assertEquals(0, ledger.queuedCount(PLAYER));
            assertEquals(0, ledger.cooldownUntil(PLAYER, "warrior"));
        }
    }

    @Test void newerSchemaIsNotOpenedOrRewritten() throws Exception {
        try (var ignored = ledger()) { assertNotNull(ignored); }
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + temporary.resolve("kits.sqlite"));
             var statement = connection.createStatement()) {
            statement.execute("UPDATE kit_metadata SET value='99' WHERE key='schema_version'");
        }
        SQLException failure = assertThrows(SQLException.class, this::ledger);
        assertTrue(failure.getMessage().contains("Unsupported kit ledger schema version"));
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + temporary.resolve("kits.sqlite"));
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT value FROM kit_metadata WHERE key='schema_version'")) {
            assertTrue(rows.next()); assertEquals("99", rows.getString(1));
        }
    }

    private static void grant(KitLedger ledger, UUID player, String kit, List<KitLedger.Payload> items, int capacity) throws SQLException {
        ledger.commitPrepared(ledger.prepareGrant(player, kit, 100, 0, items, capacity));
    }
    private static void assertPayloads(List<KitLedger.Payload> expected, List<KitLedger.Payload> actual) {
        assertEquals(expected.size(), actual.size());
        for (int index = 0; index < expected.size(); index++) {
            assertEquals(expected.get(index).slot(), actual.get(index).slot());
            assertArrayEquals(expected.get(index).bytes(), actual.get(index).bytes());
        }
    }
    private static void assertReason(KitLedger.Reason reason, org.junit.jupiter.api.function.Executable action) {
        assertEquals(reason, assertThrows(KitLedger.RejectedException.class, action).reason());
    }
}
