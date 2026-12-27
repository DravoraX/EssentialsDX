package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.economy.SqlEconomyLedger;
import com.dravorax.essentialsdx.economy.SqlEconomyLedger.SaleRecord;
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

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1:55439/edx_test.*")
class RegionalSaleStorePostgresTest {
    private static final String USER = "edxtest";
    private static final String EU = "eu-worker";
    private static final String SA = "sa-worker";
    private static final UUID CONSOLE = new UUID(0L, 0L);
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final BigDecimal PRICE = new BigDecimal("3.25");
    private static final BigDecimal MAX = new BigDecimal("100.00");
    private static final BooleanSupplier CURRENT = () -> true;

    @Test void boundIntentBlocksTransferAndSameWorkerReconnectCreditsOnce() throws Exception {
        String url = isolated();
        var player = UUID.randomUUID();
        var sale = sale(player);
        var birth = lease(EU, 8);
        var rejoined = lease(EU, 9);
        try (var source = new RegionalLedger(url, USER, "");
             var destination = new RegionalLedger(url, USER, "");
             var left = accounts(source); var right = accounts(destination)) {
            var eu = new RegionalSaleStore(source, left, EU);
            var sa = new RegionalSaleStore(destination, right, SA);
            assertTrue(eu.begin(sale, birth, CURRENT));
            assertFalse(eu.begin(sale(player), birth, CURRENT));
            assertTrue(sa.blocksTransfer(player));
            assertEquals(new RegionalSaleStore.Pending(sale.id(), player, "DEBIT_INTENT", EU, birth.sessionId(), 8),
                    destination.transaction(connection -> RegionalSaleStore.pending(connection, player).orElseThrow()));
            assertTrue(sa.findSale(player, sale.id()).isEmpty());
            assertTrue(eu.findSale(UUID.randomUUID(), sale.id()).isEmpty());
            assertEquals(sale.items(), eu.findSale(player, sale.id()).orElseThrow().items());

            assertThrows(IllegalStateException.class, () -> left.saleState(sale.id(), "ITEMS_SAVED"));
            assertThrows(IllegalStateException.class, () -> left.completeSale(sale.id(), ZERO, MAX));
            assertThrows(IllegalStateException.class, () -> sa.confirm(player, sale.id(), lease(SA, 10), CURRENT, ZERO, MAX));
            assertThrows(IllegalStateException.class, () -> eu.confirm(player, sale.id(), lease(EU, 8), CURRENT, ZERO, MAX));
            assertEquals(0, right.lookupBalance(player, ZERO).signum());
            assertTrue(eu.blocksTransfer(player));

            var credited = eu.confirm(player, sale.id(), rejoined, CURRENT, ZERO, MAX);
            assertTrue(credited.successful());
            assertEquals(PRICE, credited.balance());
            assertEquals(credited, eu.confirm(player, sale.id(), rejoined, CURRENT, ZERO, MAX));
            assertEquals(PRICE, right.lookupBalance(player, ZERO));
            assertFalse(sa.blocksTransfer(player));
            assertEquals("COMPLETE", eu.review(sale.id()).orElseThrow().state());
            assertThrows(IllegalStateException.class, () -> eu.cancelUnstarted(player, sale.id(), birth));
        }
    }

    @Test void changedFenceRollsBackBothIntentCreationAndCredit() throws Exception {
        var player = UUID.randomUUID();
        var sale = sale(player);
        var auth = lease(EU, 4);
        try (var ledger = new RegionalLedger(isolated(), USER, ""); var accounts = accounts(ledger)) {
            var store = new RegionalSaleStore(ledger, accounts, EU);
            var checks = new AtomicInteger();
            assertThrows(IllegalStateException.class,
                    () -> store.begin(sale, auth, () -> checks.incrementAndGet() < 3));
            assertTrue(store.review(sale.id()).isEmpty());
            assertFalse(store.blocksTransfer(player));
            assertTrue(store.begin(sale, auth, CURRENT));

            checks.set(0);
            assertThrows(IllegalStateException.class,
                    () -> store.confirm(player, sale.id(), auth, () -> checks.incrementAndGet() < 4, ZERO, MAX));
            assertEquals("DEBIT_INTENT", store.review(sale.id()).orElseThrow().state());
            assertEquals(0, accounts.lookupBalance(player, ZERO).signum());
            assertTrue(store.confirm(player, sale.id(), auth, CURRENT, ZERO, MAX).successful());
            assertEquals(PRICE, accounts.lookupBalance(player, ZERO));
        }
    }

    @Test void unstartedCancellationRequiresExactBirthEvenAfterTheLeaseChanged() throws Exception {
        var player = UUID.randomUUID();
        var sale = sale(player);
        var birth = lease(EU, 5);
        var next = lease(SA, 6);
        try (var ledger = new RegionalLedger(isolated(), USER, ""); var accounts = accounts(ledger)) {
            var store = new RegionalSaleStore(ledger, accounts, EU);
            assertTrue(store.begin(sale, birth, CURRENT));
            assertThrows(IllegalStateException.class,
                    () -> store.cancelUnstarted(player, sale.id(), lease(EU, 5)));
            ledger.transaction(connection -> { RegionalLedger.fence(connection, player, next); return null; });
            store.cancelUnstarted(player, sale.id(), birth);
            store.cancelUnstarted(player, sale.id(), birth);
            assertFalse(store.blocksTransfer(player));
            assertEquals("CANCELLED", store.review(sale.id()).orElseThrow().state());
            assertThrows(IllegalStateException.class, () -> store.begin(sale(player), birth, CURRENT));
            assertEquals(0, accounts.lookupBalance(player, ZERO).signum());
        }
    }

    @Test void reviewedCancellationPreservesItsReasonAndCannotUndoOrRaceACredit() throws Exception {
        var player = UUID.randomUUID();
        var sale = sale(player);
        var auth = lease(EU, 12);
        try (var ledger = new RegionalLedger(isolated(), USER, ""); var accounts = accounts(ledger)) {
            var eu = new RegionalSaleStore(ledger, accounts, EU);
            var sa = new RegionalSaleStore(ledger, accounts, SA);
            assertTrue(eu.begin(sale, auth, CURRENT));
            var preview = eu.review(sale.id()).orElseThrow();
            assertEquals(List.of(preview), sa.pendingPage(1, 1).records());
            assertEquals(1L, eu.pendingPage(2, 1).total());
            assertTrue(eu.pendingPage(2, 1).records().isEmpty());
            assertThrows(IllegalArgumentException.class,
                    () -> sa.cancelReviewed(preview, CONSOLE, "Console", "Wrong worker", CURRENT));
            assertThrows(IllegalArgumentException.class,
                    () -> eu.cancelReviewed(preview, player, "Player", "Not console", CURRENT));
            assertFalse(eu.cancelReviewed(preview, CONSOLE, "Console", "Player remains online", () -> false));
            var checks = new AtomicInteger();
            assertThrows(IllegalStateException.class, () ->
                    eu.cancelReviewed(preview, CONSOLE, "Console", "Player arrived during review commit",
                            () -> checks.incrementAndGet() < 3));
            assertEquals(preview, eu.review(sale.id()).orElseThrow());
            assertTrue(eu.recoveryAudits(sale.id(), 10).isEmpty());

            assertFalse(eu.confirm(player, sale.id(), auth, CURRENT, ZERO, BigDecimal.ONE).successful());
            assertFalse(eu.cancelReviewed(preview, CONSOLE, "Console", "Review state changed", CURRENT));
            var declined = eu.review(sale.id()).orElseThrow();
            assertEquals("REVIEW", declined.state());
            assertTrue(sa.blocksTransfer(player));
            assertTrue(eu.cancelReviewed(declined, CONSOLE, "Console", "Restored items after declined payout", CURRENT));
            assertFalse(eu.cancelReviewed(declined, CONSOLE, "Console", "Replayed confirmation", CURRENT));
            var log = sa.recoveryAudits(sale.id(), 10).getFirst();
            assertEquals(sale.id(), log.saleId());
            assertEquals(CONSOLE, log.actor());
            assertEquals("Console", log.actorName());
            assertEquals("Restored items after declined payout", log.reason());
            assertEquals(0, accounts.lookupBalance(player, ZERO).signum());
            assertFalse(sa.blocksTransfer(player));

            var next = sale(player);
            assertTrue(eu.begin(next, auth, CURRENT));
            var stale = eu.review(next.id()).orElseThrow();
            assertTrue(eu.confirm(player, next.id(), auth, CURRENT, ZERO, MAX).successful());
            assertFalse(eu.cancelReviewed(stale, CONSOLE, "Console", "Already credited", CURRENT));
            assertEquals(PRICE, accounts.lookupBalance(player, ZERO));
        }
    }

    @Test void independentWorkersCannotReserveTwoUnresolvedSalesForOnePlayer() throws Exception {
        String url = isolated();
        var player = UUID.randomUUID();
        var auth = lease(EU, 2);
        try (var first = new RegionalLedger(url, USER, ""); var other = new RegionalLedger(url, USER, "");
             var left = accounts(first); var right = accounts(other);
             var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var one = new RegionalSaleStore(first, left, EU);
            var two = new RegionalSaleStore(other, right, EU);
            var gate = new CountDownLatch(1);
            var a = executor.submit(() -> { gate.await(); return one.begin(sale(player), auth, CURRENT); });
            var b = executor.submit(() -> { gate.await(); return two.begin(sale(player), auth, CURRENT); });
            gate.countDown();
            assertTrue(a.get(5, TimeUnit.SECONDS) ^ b.get(5, TimeUnit.SECONDS));
            assertEquals(1L, one.pendingPage(1, 100).total());
            assertTrue(two.blocksTransfer(player));
        }
    }

    private static SaleRecord sale(UUID player) {
        return new SaleRecord(UUID.randomUUID(), player, "Seller", "inventory: [test]", PRICE, "PREPARED");
    }

    private static FencedPlayerWrite lease(String worker, long token) {
        return new FencedPlayerWrite(UUID.randomUUID(), worker, worker.equals(EU) ? "eu" : "sa", token, 1);
    }

    private static SqlEconomyLedger accounts(RegionalLedger ledger) {
        return SqlEconomyLedger.sharedPostgres(new SqlEconomyLedger.TransactionHost() {
            @Override public <T> T transaction(SqlEconomyLedger.SqlWork<T> work) { return ledger.transaction(work::run); }
        });
    }

    private static String isolated() throws Exception {
        String url = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_reg_sale_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(url, USER, ""); var sql = connection.createStatement()) {
            sql.execute("CREATE SCHEMA " + schema);
        }
        return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
    }
}
