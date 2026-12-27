package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.kits.storage.KitLedger;
import com.dravorax.essentialsdx.kits.storage.KitLedger.Payload;
import com.dravorax.essentialsdx.regional.RegionalKitStore.CatalogVersion;
import com.dravorax.essentialsdx.regional.RegionalKitStore.Change;
import com.dravorax.essentialsdx.regional.RegionalKitStore.Grant;
import com.dravorax.essentialsdx.regional.RegionalKitStore.Reason;
import java.math.BigDecimal;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.function.Executable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1:55439/edx_test.*")
class RegionalKitStorePostgresTest {
    private static final String USER = "edxtest";
    private static final String EU = "eu-worker";
    private static final String SA = "sa-worker";
    private static final String KIT = "starter";
    private static final BigDecimal FREE = BigDecimal.ZERO;
    private static final BigDecimal PRICE = new BigDecimal("3.25");
    private static final BooleanSupplier CURRENT = () -> true;
    private static final CatalogVersion FIRST = new CatalogVersion(1, "1".repeat(64));
    private static final CatalogVersion NEXT = new CatalogVersion(2, "2".repeat(64));
    private static final Payload HELMET = new Payload(39, new byte[] {11});
    private static final Payload OFFHAND = new Payload(40, new byte[] {12, 13});
    private static final Payload FOOD = new Payload(10, new byte[] {14, 15, 16});
    private static final Payload FOOD_REMAINDER = new Payload(10, new byte[] {14, 15});

    @Test void sharedCooldownAndOperationReplayNeverChargeOrQueueTwice() throws Exception {
        String url = isolated();
        UUID player = UUID.randomUUID();
        var origin = lease(EU, 1);
        var destination = lease(SA, 2);
        var grant = grant(player, 1, 3_600_000, 0, FIRST, PRICE, List.of(HELMET, OFFHAND));
        try (var first = new RegionalLedger(url, USER, ""); var second = new RegionalLedger(url, USER, "")) {
            var eu = new RegionalKitStore(first, EU);
            var sa = new RegionalKitStore(second, SA);
            eu.activateCatalog(FIRST);
            sa.activateCatalog(FIRST);
            chargeFixture(first);
            eu.grant(grant, origin, CURRENT, charge(true));
            long originalCooldown = eu.snapshot(player).cooldowns().get(KIT);
            assertTrue(originalCooldown > 0);
            sa.grant(grant, destination, CURRENT, charge(true));
            assertEquals(originalCooldown, sa.snapshot(player).cooldowns().get(KIT));
            assertEquals(List.of(HELMET, OFFHAND), sa.queued(player, 41).stream()
                    .map(RegionalKitStore.Queued::payload).toList());
            assertEquals(1, charges(second));
            assertReason(Reason.COOLDOWN, () -> sa.grant(grant(player, 1, 0, 0, FIRST, PRICE, List.of(FOOD)),
                    destination, CURRENT, charge(true)));
            assertThrows(IllegalStateException.class, () -> eu.grant(grant, origin, CURRENT, charge(true)));
            assertReason(Reason.STATE, () -> sa.grant(new Grant(grant.operation(), player, KIT, 1, 3_600_000, 0, 41,
                    List.of(FOOD), FIRST, PRICE), destination, CURRENT, charge(true)));
            assertEquals(1, charges(second));
        }
    }

    @Test void refusedPaymentAndLostAuthorityRollBackChargeStateAndEscrow() throws Exception {
        UUID player = UUID.randomUUID();
        var owner = lease(EU, 1);
        var grant = grant(player, 1, 0, 1, FIRST, PRICE, List.of(FOOD));
        try (var ledger = new RegionalLedger(isolated(), USER, "")) {
            var store = new RegionalKitStore(ledger, EU);
            store.activateCatalog(FIRST);
            chargeFixture(ledger);
            assertReason(Reason.FUNDS, () -> store.grant(grant, owner, CURRENT, charge(false)));
            assertEquals(0, charges(ledger));
            assertEquals(0, store.snapshot(player).queuedItems());
            assertTrue(store.snapshot(player).tiers().isEmpty());
            var checks = new AtomicInteger();
            assertReason(Reason.STATE, () -> store.grant(grant, owner, () -> checks.incrementAndGet() < 4, charge(true)));
            assertEquals(0, charges(ledger));
            assertEquals(0, store.snapshot(player).queuedItems());
            assertTrue(store.snapshot(player).tiers().isEmpty());
            store.grant(grant, owner, CURRENT, charge(true));
            assertEquals(1, charges(ledger));
            assertEquals(1, store.snapshot(player).queuedItems());
        }
    }

    @Test void reviewedUpgradesKeepLifetimeClaimsAndChargeOnlyTheWinningTierChange() throws Exception {
        String url = isolated();
        UUID player = UUID.randomUUID(), upgrade = UUID.randomUUID();
        var firstLease = lease(EU, 4);
        var secondLease = lease(SA, 5);
        try (var first = new RegionalLedger(url, USER, ""); var second = new RegionalLedger(url, USER, "")) {
            var eu = new RegionalKitStore(first, EU);
            var sa = new RegionalKitStore(second, SA);
            eu.activateCatalog(FIRST);
            chargeFixture(first);
            eu.grant(grant(player, 1, 0, 1, FIRST, FREE, List.of(HELMET)), firstLease, CURRENT, null);
            long cooldown = eu.snapshot(player).cooldowns().get(KIT);
            sa.upgrade(upgrade, player, KIT, 1, FIRST, PRICE, secondLease, CURRENT, charge(true));
            sa.upgrade(upgrade, player, KIT, 1, FIRST, PRICE, secondLease, CURRENT, charge(true));
            assertReason(Reason.TIER, () -> sa.upgrade(UUID.randomUUID(), player, KIT, 1, FIRST, PRICE,
                    secondLease, CURRENT, charge(true)));
            assertEquals(2, eu.snapshot(player).tiers().get(KIT));
            assertEquals(cooldown, eu.snapshot(player).cooldowns().get(KIT));
            assertReason(Reason.CLAIM_LIMIT, () -> sa.grant(grant(player, 2, 0, 1, FIRST, PRICE, List.of(FOOD)),
                    secondLease, CURRENT, charge(true)));
            assertEquals(1, charges(first));
            assertEquals(1, sa.snapshot(player).queuedItems());
        }
    }

    @Test void savedOriginReceiptSettlesPartialDeliveryOnceAfterReconnect() throws Exception {
        String url = isolated();
        UUID player = UUID.randomUUID(), receipt = UUID.randomUUID();
        var birth = lease(EU, 8);
        var recovered = lease(EU, 9);
        try (var first = new RegionalLedger(url, USER, ""); var second = new RegionalLedger(url, USER, "")) {
            var eu = new RegionalKitStore(first, EU);
            var sa = new RegionalKitStore(second, SA);
            eu.activateCatalog(FIRST);
            eu.grant(grant(player, 1, 0, 0, FIRST, FREE, List.of(FOOD, HELMET, OFFHAND)), birth, CURRENT, null);
            var available = eu.queued(player, 41);
            var changes = List.of(new Change(available.get(0), FOOD_REMAINDER), new Change(available.get(1), null));
            eu.prepare(player, receipt, changes, FIRST, birth, CURRENT);
            assertTrue(sa.blocksTransfer(player));
            assertEquals(new RegionalKitStore.Pending(receipt, player, EU, birth.sessionId(), 8),
                    second.transaction(connection -> RegionalKitStore.pending(connection, player).orElseThrow()));
            assertEquals(1, sa.snapshot(player).queuedItems());
            assertEquals(2, sa.snapshot(player).reviewItems());
            assertTrue(sa.queued(player, 41).isEmpty());
            assertReason(Reason.BUSY, () -> eu.prepare(player, UUID.randomUUID(), changes, FIRST, birth, CURRENT));
            assertReason(Reason.STATE, () -> sa.confirm(player, receipt, lease(SA, 9), CURRENT));
            assertThrows(IllegalStateException.class, () -> eu.confirm(player, receipt, lease(EU, 8), CURRENT));
            assertReason(Reason.STATE, () -> eu.confirm(player, receipt, recovered, () -> false));
            eu.confirm(player, receipt, recovered, CURRENT);
            eu.confirm(player, receipt, recovered, CURRENT);
            assertFalse(sa.blocksTransfer(player));
            assertEquals(List.of(FOOD_REMAINDER, OFFHAND), sa.queued(player, 41).stream()
                    .map(RegionalKitStore.Queued::payload).toList());
            assertReason(Reason.STATE, () -> eu.prepare(player, receipt,
                    List.of(new Change(sa.queued(player, 1).getFirst(), null)), FIRST, recovered, CURRENT));
            assertEquals(0, sa.snapshot(player).reviewItems());
        }
    }

    @Test void failedPreparationAndRetiredBirthCancellationPreserveTheExactEscrow() throws Exception {
        UUID player = UUID.randomUUID(), receipt = UUID.randomUUID();
        var birth = lease(EU, 5);
        var next = lease(SA, 6);
        try (var ledger = new RegionalLedger(isolated(), USER, "")) {
            var store = new RegionalKitStore(ledger, EU);
            store.activateCatalog(FIRST);
            store.grant(grant(player, 1, 0, 0, FIRST, FREE, List.of(FOOD)), birth, CURRENT, null);
            var original = store.queued(player, 41);
            var change = new Change(original.getFirst(), null);
            var checks = new AtomicInteger();
            assertReason(Reason.STATE, () -> store.prepare(player, receipt, List.of(change), FIRST, birth,
                    () -> checks.incrementAndGet() < 4));
            assertFalse(store.blocksTransfer(player));
            assertEquals(original, store.queued(player, 41));
            var stale = new RegionalKitStore.Queued(original.getFirst().id(), FOOD_REMAINDER);
            assertReason(Reason.STATE, () -> store.prepare(player, receipt, List.of(new Change(stale, null)), FIRST, birth, CURRENT));
            store.prepare(player, receipt, List.of(change), FIRST, birth, CURRENT);
            ledger.transaction(connection -> { RegionalLedger.fence(connection, player, next); return null; });
            assertReason(Reason.STATE, () -> store.cancelUnstarted(player, receipt, lease(EU, 5)));
            store.cancelUnstarted(player, receipt, birth);
            store.cancelUnstarted(player, receipt, birth);
            assertFalse(store.blocksTransfer(player));
            assertEquals(original, store.queued(player, 41));
        }
    }

    @Test void newCatalogRejectsStaleWritesWhileExistingOriginRecoveryCanFinish() throws Exception {
        String url = isolated();
        UUID player = UUID.randomUUID(), receipt = UUID.randomUUID();
        var birth = lease(EU, 1);
        try (var first = new RegionalLedger(url, USER, ""); var second = new RegionalLedger(url, USER, "")) {
            var eu = new RegionalKitStore(first, EU);
            var sa = new RegionalKitStore(second, SA);
            eu.activateCatalog(FIRST);
            assertReason(Reason.CATALOG, () -> sa.activateCatalog(new CatalogVersion(1, NEXT.digest())));
            eu.grant(grant(player, 1, 0, 0, FIRST, FREE, List.of(FOOD, OFFHAND)), birth, CURRENT, null);
            var saved = eu.queued(player, 41);
            eu.prepare(player, receipt, List.of(new Change(saved.getFirst(), null)), FIRST, birth, CURRENT);
            sa.activateCatalog(NEXT);
            assertReason(Reason.CATALOG, () -> eu.activateCatalog(FIRST));
            assertReason(Reason.CATALOG, () -> eu.grant(grant(player, 1, 0, 0, FIRST, FREE, List.of(HELMET)),
                    birth, CURRENT, null));
            assertTrue(sa.blocksTransfer(player));
            eu.confirm(player, receipt, birth, CURRENT);
            assertFalse(sa.blocksTransfer(player));
            assertReason(Reason.CATALOG, () -> eu.prepare(player, UUID.randomUUID(), List.of(new Change(saved.getLast(), null)),
                    FIRST, birth, CURRENT));
            assertEquals(List.of(saved.getLast()), sa.queued(player, 1));
            sa.grant(grant(player, 1, 0, 0, NEXT, FREE, List.of(HELMET)), lease(SA, 2), CURRENT, null);
            assertEquals(List.of(OFFHAND, HELMET), eu.queued(player, 41).stream()
                    .map(RegionalKitStore.Queued::payload).toList());
        }
    }

    @Test void exactOfflineAbandonmentAuditsAndQuarantinesOnlyTheAmbiguousStacks() throws Exception {
        String url = isolated();
        UUID player = UUID.randomUUID(), receipt = UUID.randomUUID();
        var birth = lease(EU, 1);
        String reason = "Inventory could not be verified after the original worker restarted";
        try (var first = new RegionalLedger(url, USER, ""); var second = new RegionalLedger(url, USER, "")) {
            var eu = new RegionalKitStore(first, EU);
            var sa = new RegionalKitStore(second, SA);
            eu.activateCatalog(FIRST);
            eu.grant(grant(player, 1, 0, 0, FIRST, FREE, List.of(FOOD, OFFHAND)), birth, CURRENT, null);
            var original = eu.queued(player, 41);
            eu.prepare(player, receipt, List.of(new Change(original.getFirst(), FOOD_REMAINDER)), FIRST, birth, CURRENT);
            var expected = eu.pending(player).orElseThrow();
            assertThrows(IllegalArgumentException.class, () -> sa.abandonReviewed(expected, reason, CURRENT));
            assertFalse(eu.abandonReviewed(expected, reason, () -> false));
            var checks = new AtomicInteger();
            assertReason(Reason.STATE, () -> eu.abandonReviewed(expected, reason, () -> checks.incrementAndGet() < 3));
            assertTrue(sa.blocksTransfer(player));
            assertTrue(sa.abandonment(receipt).isEmpty());
            assertTrue(eu.abandonReviewed(expected, reason, CURRENT));
            assertFalse(eu.abandonReviewed(expected, reason, CURRENT));
            assertFalse(sa.blocksTransfer(player));
            assertEquals(List.of(original.getLast()), sa.queued(player, 41));
            assertEquals(new RegionalKitStore.Abandonment(receipt, player, EU, reason, 1), sa.abandonment(receipt).orElseThrow());
            assertReason(Reason.STATE, () -> eu.confirm(player, receipt, birth, CURRENT));
            second.transaction(connection -> {
                try (var query = connection.prepareStatement("""
                        SELECT q.original,q.planned_remainder,a.actor
                        FROM edx_region_kit_delivery_quarantine q
                        JOIN edx_region_kit_delivery_abandonment a ON a.delivery_id=q.delivery_id
                        WHERE q.delivery_id=?
                        """)) {
                    query.setObject(1, receipt);
                    try (var rows = query.executeQuery()) {
                        assertTrue(rows.next());
                        assertArrayEquals(FOOD.bytes(), rows.getBytes(1));
                        assertArrayEquals(FOOD_REMAINDER.bytes(), rows.getBytes(2));
                        assertEquals(new UUID(0, 0), rows.getObject(3, UUID.class));
                        assertFalse(rows.next());
                    }
                }
                return null;
            });
        }
    }

    @Test void concurrentPoolsCannotReserveTheSamePlayerEscrowTwice() throws Exception {
        String url = isolated();
        UUID player = UUID.randomUUID();
        var owner = lease(EU, 1);
        try (var first = new RegionalLedger(url, USER, ""); var second = new RegionalLedger(url, USER, "");
             var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var one = new RegionalKitStore(first, EU);
            var two = new RegionalKitStore(second, EU);
            one.activateCatalog(FIRST);
            one.grant(grant(player, 1, 0, 0, FIRST, FREE, List.of(FOOD)), owner, CURRENT, null);
            var change = new Change(one.queued(player, 1).getFirst(), null);
            var start = new CountDownLatch(1);
            var a = threads.submit(() -> { start.await(); return reserve(one, player, change, owner); });
            var b = threads.submit(() -> { start.await(); return reserve(two, player, change, owner); });
            start.countDown();
            assertTrue(a.get(5, TimeUnit.SECONDS) ^ b.get(5, TimeUnit.SECONDS));
            assertEquals(1, one.snapshot(player).reviewItems());
        }
    }

    @Test void largeEscrowIsBoundedAndCapacityRefusalOccursBeforePayment() throws Exception {
        UUID player = UUID.randomUUID();
        var owner = lease(EU, 1);
        var payload = new Payload(0, new byte[KitLedger.MAX_ITEM_BYTES]);
        var grantItems = java.util.Collections.nCopies(KitLedger.MAX_GRANT_BYTES / KitLedger.MAX_ITEM_BYTES, payload);
        try (var ledger = new RegionalLedger(isolated(), USER, "")) {
            var store = new RegionalKitStore(ledger, EU);
            store.activateCatalog(FIRST);
            chargeFixture(ledger);
            for (int n = 0; n < KitLedger.MAX_PLAYER_BYTES / KitLedger.MAX_GRANT_BYTES; n++) {
                store.grant(new Grant(UUID.randomUUID(), player, KIT, 1, 0, 0, 100, grantItems, FIRST, FREE),
                        owner, CURRENT, null);
            }
            assertEquals(64, store.snapshot(player).queuedItems());
            assertEquals(grantItems.size(), store.queued(player, 41).size());
            assertReason(Reason.CAPACITY, () -> store.grant(new Grant(UUID.randomUUID(), player, KIT, 1, 0, 0,
                    100, List.of(FOOD), FIRST, PRICE), owner, CURRENT, charge(true)));

            var other = UUID.randomUUID();
            store.grant(grant(other, 1, 0, 0, FIRST, FREE, java.util.Collections.nCopies(41, FOOD)),
                    owner, CURRENT, null);
            assertReason(Reason.CAPACITY, () -> store.grant(grant(other, 1, 0, 0, FIRST, PRICE, List.of(FOOD)),
                    owner, CURRENT, charge(true)));
            assertEquals(0, charges(ledger));
        }
    }

    @Test void verifiedExperienceSettlesOnceUnderANewerOriginLeaseAndKeepsExistingCooldown() throws Exception {
        String url = isolated();
        UUID player = UUID.randomUUID(), reference = UUID.randomUUID();
        var birth = lease(EU, 1);
        try (var first = new RegionalLedger(url, USER, ""); var second = new RegionalLedger(url, USER, "")) {
            var origin = new RegionalKitStore(first, EU);
            var other = new RegionalKitStore(second, SA);
            origin.activateCatalog(FIRST);
            origin.grant(grant(player, 1, 3_600_000, 1, FIRST, FREE, List.of(FOOD)), birth, CURRENT, null);
            var before = origin.snapshot(player);
            origin.prepareExperience(player, reference, KIT, 1, 10, FIRST, birth, CURRENT);
            assertEquals(new RegionalKitStore.Pending(reference, player, EU, birth.sessionId(), 1,
                    RegionalKitStore.NativeKind.EXPERIENCE), other.pending(player).orElseThrow());
            assertEquals(before, other.snapshot(player));
            assertTrue(other.blocksTransfer(player));
            assertReason(Reason.BUSY, () -> origin.upgrade(UUID.randomUUID(), player, KIT, 1, FIRST, FREE, birth, CURRENT, null));
            assertReason(Reason.STATE, () -> origin.confirm(player, reference, birth, CURRENT));
            assertReason(Reason.STATE, () -> other.confirmExperience(player, reference, lease(SA, 2), CURRENT));
            assertEquals(before, origin.snapshot(player));

            var returned = lease(EU, 3);
            origin.confirmExperience(player, reference, returned, CURRENT);
            origin.confirmExperience(player, reference, returned, CURRENT);
            var upgraded = other.snapshot(player);
            assertEquals(2, upgraded.tiers().get(KIT));
            assertEquals(before.cooldowns(), upgraded.cooldowns());
            assertEquals(before.queuedItems(), upgraded.queuedItems());
            assertFalse(other.blocksTransfer(player));
            assertReason(Reason.TIER, () -> origin.prepareExperience(player, UUID.randomUUID(), KIT, 1, 10, FIRST, returned, CURRENT));
        }
    }

    @Test void experienceAbandonmentPreservesEscrowAndTierAndAuditsReviewedLevels() throws Exception {
        UUID player = UUID.randomUUID(), reference = UUID.randomUUID();
        var birth = lease(EU, 1);
        try (var ledger = new RegionalLedger(isolated(), USER, "")) {
            var store = new RegionalKitStore(ledger, EU);
            store.activateCatalog(FIRST);
            store.grant(grant(player, 1, 0, 0, FIRST, FREE, List.of(FOOD)), birth, CURRENT, null);
            store.prepareExperience(player, reference, KIT, 1, 12, FIRST, birth, CURRENT);
            var pending = store.pending(player).orElseThrow();
            assertFalse(store.abandonReviewed(pending, "Review player backup", () -> false));
            assertTrue(store.abandonReviewed(pending, "Review player backup", CURRENT));
            assertFalse(store.abandonReviewed(pending, "Second review cannot change the audit", CURRENT));
            assertEquals(new RegionalKitStore.Abandonment(reference, player, EU, "Review player backup", 0, 12),
                    store.abandonment(reference).orElseThrow());
            assertFalse(store.blocksTransfer(player));
            assertEquals(1, store.snapshot(player).tiers().get(KIT));
            assertEquals(FOOD, store.queued(player, 1).getFirst().payload());
            assertReason(Reason.STATE, () -> store.confirmExperience(player, reference, birth, CURRENT));
        }
    }

    @Test void legacyInventoryConstraintMigratesWithoutReleasingItsPendingReceipt() throws Exception {
        UUID owner = UUID.randomUUID(), upgradingPlayer = UUID.randomUUID();
        UUID oldReference = UUID.randomUUID(), xpReference = UUID.randomUUID();
        var birth = lease(EU, 1);
        try (var ledger = new RegionalLedger(isolated(), USER, "")) {
            var previous = new RegionalKitStore(ledger, EU);
            previous.activateCatalog(FIRST);
            previous.grant(grant(owner, 1, 0, 0, FIRST, FREE, List.of(FOOD)), birth, CURRENT, null);
            previous.prepare(owner, oldReference, List.of(new Change(previous.queued(owner, 1).getFirst(), null)),
                    FIRST, birth, CURRENT);
            ledger.transaction(connection -> {
                try (var sql = connection.createStatement()) {
                    sql.execute("ALTER TABLE edx_region_kit_delivery DROP CONSTRAINT edx_region_kit_native_count");
                    sql.execute("ALTER TABLE edx_region_kit_delivery ADD CONSTRAINT edx_region_kit_delivery_item_count_check"
                            + " CHECK(item_count BETWEEN 1 AND 41)");
                }
                return null;
            });

            var current = new RegionalKitStore(ledger, EU);
            assertEquals(RegionalKitStore.NativeKind.DELIVERY, current.pending(owner).orElseThrow().kind());
            current.prepareExperience(upgradingPlayer, xpReference, KIT, 1, 10, FIRST, birth, CURRENT);
            assertEquals(RegionalKitStore.NativeKind.EXPERIENCE, current.pending(upgradingPlayer).orElseThrow().kind());
            current.cancelUnstarted(upgradingPlayer, xpReference, birth);
            assertFalse(current.blocksTransfer(upgradingPlayer));
            assertReason(Reason.STATE, () -> current.confirmExperience(upgradingPlayer, xpReference, birth, CURRENT));
            current.confirm(owner, oldReference, birth, CURRENT);
            assertFalse(current.blocksTransfer(owner));
        }
    }

    @Test void firstProfileQueuesSuppliesOnceWithoutAnyKitCatalogAcrossWorkers() throws Exception {
        String url = isolated();
        UUID player = UUID.randomUUID();
        UUID existing = UUID.randomUUID();
        var origin = lease(EU, 1);
        var destination = lease(SA, 2);
        try (var first = new RegionalLedger(url, USER, ""); var second = new RegionalLedger(url, USER, "")) {
            var eu = new RegionalKitStore(first, EU);
            var sa = new RegionalKitStore(second, SA);
            var beforeActivation = new RegionalProfileStore(first);
            var source = new RegionalProfileStore(first, List.of(FOOD, HELMET));
            var target = new RegionalProfileStore(second, List.of(FOOD, HELMET));
            beforeActivation.checkpoint(existing, UUID.randomUUID(), origin, "Existing", 10, 20, 0);
            source.checkpoint(existing, UUID.randomUUID(), origin, "Existing", 10, 30, 0);
            assertTrue(eu.starterQueued(existing).orElseThrow().isEmpty());
            assertTrue(eu.starterQueued(player).isEmpty());
            UUID visit = UUID.randomUUID();
            source.checkpoint(player, visit, origin, "New", 40, 40, 0);
            source.checkpoint(player, visit, origin, "New", 40, 50, 10);
            var initial = eu.starterQueued(player).orElseThrow();
            assertEquals(List.of(FOOD, HELMET), initial.stream().map(RegionalKitStore.Queued::payload).toList());
            assertTrue(eu.queued(player, 41).isEmpty());
            assertEquals(0, eu.snapshot(player).queuedItems());
            var partial = new Change(initial.get(0), FOOD_REMAINDER);
            UUID cancelled = UUID.randomUUID();
            eu.prepareStarter(player, cancelled, List.of(partial), origin, CURRENT);
            assertTrue(sa.blocksTransfer(player));
            assertTrue(sa.starterQueued(player).isEmpty());
            assertEquals(0, eu.snapshot(player).reviewItems());
            eu.cancelUnstarted(player, cancelled, origin);
            assertEquals(initial, sa.starterQueued(player).orElseThrow());

            UUID receipt = UUID.randomUUID();
            eu.prepareStarter(player, receipt, List.of(partial), origin, CURRENT);
            assertReason(Reason.STATE, () -> sa.confirm(player, receipt, destination, CURRENT));
            assertTrue(sa.blocksTransfer(player));
            eu.confirm(player, receipt, origin, CURRENT);
            eu.confirm(player, receipt, origin, CURRENT);
            assertFalse(sa.blocksTransfer(player));
            target.checkpoint(player, UUID.randomUUID(), destination, "New", 40, 60, 10);
            assertThrows(IllegalStateException.class, () -> source.checkpoint(player, visit, origin, "New", 40, 99, 0));
            var remaining = sa.starterQueued(player).orElseThrow();
            assertEquals(List.of(FOOD_REMAINDER, HELMET), remaining.stream().map(RegionalKitStore.Queued::payload).toList());
            UUID lastReceipt = UUID.randomUUID();
            sa.prepareStarter(player, lastReceipt, remaining.stream().map(row -> new Change(row, null)).toList(), destination, CURRENT);
            sa.confirm(player, lastReceipt, destination, CURRENT);
            assertTrue(sa.starterQueued(player).orElseThrow().isEmpty());
            target.checkpoint(player, UUID.randomUUID(), destination, "New", 40, 70, 0);
            assertTrue(eu.starterQueued(player).orElseThrow().isEmpty());
        }
    }

    @Test void starterEligibilityAndEscrowRollbackTogetherAndCannotEnterPublicKitVault() throws Exception {
        UUID player = UUID.randomUUID();
        var owner = lease(EU, 1);
        try (var ledger = new RegionalLedger(isolated(), USER, "")) {
            var store = new RegionalKitStore(ledger, EU);
            var bad = new RegionalProfileStore(ledger, java.util.Collections.nCopies(42, FOOD));
            assertThrows(IllegalArgumentException.class,
                    () -> bad.checkpoint(player, UUID.randomUUID(), owner, "New", 1, 1, 0));
            assertTrue(store.starterQueued(player).isEmpty());
            var good = new RegionalProfileStore(ledger, List.of(FOOD));
            good.checkpoint(player, UUID.randomUUID(), owner, "New", 1, 2, 0);
            var starter = store.starterQueued(player).orElseThrow().getFirst();
            store.activateCatalog(FIRST);
            store.grant(grant(player, 1, 0, 0, FIRST, FREE, List.of(HELMET)), owner, CURRENT, null);
            var ordinary = store.queued(player, 41).getFirst();
            assertReason(Reason.STATE, () -> store.prepare(player, UUID.randomUUID(),
                    List.of(new Change(starter, null)), FIRST, owner, CURRENT));
            assertReason(Reason.STATE, () -> store.prepareStarter(player, UUID.randomUUID(),
                    List.of(new Change(ordinary, null)), owner, CURRENT));
            assertEquals(List.of(ordinary), store.queued(player, 41));
            assertEquals(List.of(starter), store.starterQueued(player).orElseThrow());
        }
    }

    @Test void concurrentFirstProfilesOnTwoWorkersCreateOnlyOneStarterEntitlement() throws Exception {
        String url = isolated();
        UUID player = UUID.randomUUID();
        var origin = lease(EU, 1);
        var destination = lease(SA, 2);
        List<Payload> supplies = List.of(FOOD, HELMET, OFFHAND);
        try (var first = new RegionalLedger(url, USER, ""); var second = new RegionalLedger(url, USER, "");
             var pool = Executors.newFixedThreadPool(2)) {
            var source = new RegionalProfileStore(first, supplies);
            var target = new RegionalProfileStore(second, supplies);
            var store = new RegionalKitStore(second, SA);
            var start = new CountDownLatch(1);
            var older = pool.submit(() -> {
                start.await();
                try {
                    source.checkpoint(player, UUID.randomUUID(), origin, "Concurrent", 1, 2, 1);
                } catch (IllegalStateException stale) {
                    assertTrue(stale.getMessage().contains("Stale player authority"));
                }
                return null;
            });
            var newer = pool.submit(() -> {
                start.await();
                target.checkpoint(player, UUID.randomUUID(), destination, "Concurrent", 1, 3, 1);
                return null;
            });
            start.countDown();
            older.get(10, TimeUnit.SECONDS);
            newer.get(10, TimeUnit.SECONDS);
            assertEquals(supplies, store.starterQueued(player).orElseThrow().stream().map(RegionalKitStore.Queued::payload).toList());
        }
    }

    private static Grant grant(UUID player, int tier, long cooldown, int claimLimit, CatalogVersion catalog,
                               BigDecimal price, List<Payload> items) {
        return new Grant(UUID.randomUUID(), player, KIT, tier, cooldown, claimLimit, 41, items, catalog, price);
    }

    private static void assertReason(Reason reason, Executable action) {
        assertEquals(reason, assertThrows(RegionalKitStore.Rejected.class, action).reason());
    }

    private static boolean reserve(RegionalKitStore store, UUID player, Change change, FencedPlayerWrite owner) {
        try {
            store.prepare(player, UUID.randomUUID(), List.of(change), FIRST, owner, CURRENT);
            return true;
        } catch (RegionalKitStore.Rejected rejected) {
            assertEquals(Reason.BUSY, rejected.reason());
            return false;
        }
    }

    private static FencedPlayerWrite lease(String worker, long token) {
        return new FencedPlayerWrite(UUID.randomUUID(), worker, worker.equals(EU) ? "eu" : "sa", token, 1);
    }

    private static String isolated() throws Exception {
        String url = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_reg_kit_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(url, USER, ""); var sql = connection.createStatement()) {
            sql.execute("CREATE SCHEMA " + schema);
        }
        return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
    }

    private static void chargeFixture(RegionalLedger ledger) {
        ledger.transaction(connection -> {
            try (var sql = connection.createStatement()) {
                sql.execute("CREATE TABLE test_kit_charge(id UUID PRIMARY KEY, amount DECIMAL NOT NULL)");
            }
            return null;
        });
    }

    private static RegionalKitStore.Charge charge(boolean approved) {
        return (connection, id, amount) -> {
            try (var write = connection.prepareStatement("INSERT INTO test_kit_charge(id,amount) VALUES(?,?)")) {
                write.setObject(1, id);
                write.setBigDecimal(2, amount);
                write.executeUpdate();
            }
            return approved;
        };
    }

    private static int charges(RegionalLedger ledger) {
        return ledger.transaction(connection -> {
            try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT COUNT(*) FROM test_kit_charge")) {
                rows.next();
                return rows.getInt(1);
            }
        });
    }
}
