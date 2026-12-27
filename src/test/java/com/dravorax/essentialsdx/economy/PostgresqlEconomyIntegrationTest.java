package com.dravorax.essentialsdx.economy;

import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.sql.DriverManager;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** Opt-in, isolated loopback integration test. Never deletes or resets existing tables. */
@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1:55439/edx_test.*")
class PostgresqlEconomyIntegrationTest {
    @Test void twoIndependentServerPoolsConserveFundsAndReplayOneDurableTransaction() throws Exception {
        String url = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_test_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(url, "edxtest", ""); var statement = connection.createStatement()) {
            statement.executeUpdate("CREATE SCHEMA " + schema); // Locally generated identifier only.
        }
        String scoped = url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        var a = new SqlEconomyLedger.Account(UUID.randomUUID(), "RegionA");
        var b = new SqlEconomyLedger.Account(UUID.randomUUID(), "RegionB");
        try (var first = new SqlEconomyLedger(scoped, "edxtest", "", 4);
             var second = new SqlEconomyLedger(scoped, "edxtest", "", 4);
             var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            first.balance(a, BigDecimal.valueOf(100)); second.balance(b, BigDecimal.ZERO);
            List<Future<Boolean>> jobs = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                var server = i % 2 == 0 ? first : second;
                jobs.add(workers.submit(() -> server.mutate(UUID.randomUUID(), SqlEconomyLedger.Action.TRANSFER,
                        a, b, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.valueOf(1000)).successful()));
            }
            int successes = 0;
            for (var job : jobs) if (job.get(30, TimeUnit.SECONDS)) successes++;
            assertEquals(100, successes);
            assertEquals(0, second.balance(a, BigDecimal.ZERO).compareTo(BigDecimal.ZERO));
            assertEquals(0, first.balance(b, BigDecimal.ZERO).compareTo(BigDecimal.valueOf(100)));
            UUID replay = UUID.randomUUID();
            first.mutate(replay, SqlEconomyLedger.Action.DEPOSIT, a, null, new BigDecimal("12.12345678"),
                    BigDecimal.ZERO, BigDecimal.valueOf(1000));
            second.mutate(replay, SqlEconomyLedger.Action.DEPOSIT, a, null, new BigDecimal("12.12345678"),
                    BigDecimal.ZERO, BigDecimal.valueOf(1000));
            var seller = new SqlEconomyLedger.Account(UUID.randomUUID(), "SaleSeller");
            UUID saleId = UUID.randomUUID();
            first.prepareSale(new SqlEconomyLedger.SaleRecord(saleId, seller.id(), seller.name(), "items: []",
                    new BigDecimal("12.34"), "PREPARED"));
            first.saleState(saleId, "DEBIT_INTENT"); first.saleState(saleId, "ITEMS_SAVED");
            var recoveries = new ArrayList<Future<Boolean>>();
            for (int i = 0; i < 20; i++) {
                var server = i % 2 == 0 ? first : second;
                recoveries.add(workers.submit(() -> server.completeSale(saleId, BigDecimal.ZERO, BigDecimal.valueOf(1000)).successful()));
            }
            for (var recovery : recoveries) assertTrue(recovery.get(30, TimeUnit.SECONDS));
            assertEquals(new BigDecimal("12.34"), second.balance(seller, BigDecimal.ZERO));
            assertEquals("COMPLETE", first.findSale(saleId).orElseThrow().state());
            UUID concurrentOwner = UUID.randomUUID();
            var barrier = new CountDownLatch(1);
            var admissions = new ArrayList<Future<Boolean>>();
            for (int i = 0; i < 32; i++) {
                var server = i % 2 == 0 ? first : second;
                admissions.add(workers.submit(() -> {
                    assertTrue(barrier.await(10, TimeUnit.SECONDS));
                    return server.prepareSaleIfIdle(new SqlEconomyLedger.SaleRecord(UUID.randomUUID(),
                            concurrentOwner, "NetworkSeller", "items: []", BigDecimal.ONE, "PREPARED"));
                }));
            }
            barrier.countDown(); int admitted = 0;
            for (var admission : admissions) if (admission.get(30, TimeUnit.SECONDS)) admitted++;
            assertEquals(1, admitted, "Independent pools must reserve only one unresolved sale per owner");
            var pending = first.pendingSales().stream().filter(record -> record.playerId().equals(concurrentOwner)).toList();
            assertEquals(1, pending.size());
            var actor = new SqlEconomyLedger.RecoveryActor(UUID.randomUUID(), "TestOwner");
            assertTrue(first.cancelPreparedSale(pending.getFirst().id(), actor));
            assertFalse(second.cancelPreparedSale(pending.getFirst().id(), actor));
            assertEquals(1, second.recoveryAudits(pending.getFirst().id(), 20).size());
            assertEquals(SqlEconomyLedger.RecoveryAction.CANCELLED_UNSTARTED,
                    second.recoveryAudits(pending.getFirst().id(), 20).getFirst().action());
            assertTrue(second.prepareSaleIfIdle(new SqlEconomyLedger.SaleRecord(UUID.randomUUID(),
                    concurrentOwner, "NetworkSeller", "items: []", BigDecimal.ONE, "PREPARED")));
        }
        try (var reopened = new SqlEconomyLedger(scoped, "edxtest", "", 2)) {
            assertEquals(0, reopened.balance(a, BigDecimal.ZERO).compareTo(new BigDecimal("12.12345678")));
            assertEquals(0, reopened.balance(b, BigDecimal.ZERO).compareTo(new BigDecimal("100")));
        }
    }
}
