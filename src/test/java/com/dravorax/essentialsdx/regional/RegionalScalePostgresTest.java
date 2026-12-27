package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dravora.multiregion.api.DravoraMultiRegionApi;
import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravora.multiregion.api.player.PlayerDataRestoreContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.EconomyService.Transaction;
import com.dravorax.essentialsdx.economy.SqlEconomyLedger.Account;
import com.dravorax.essentialsdx.economy.SqlEconomyLedger.Action;
import com.dravorax.essentialsdx.settings.PlayerPreferences;
import java.math.BigDecimal;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** A bounded real PostgreSQL competition test using four independent worker pools. */
@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL",
        matches = "jdbc:postgresql://127[.]0[.]0[.]1:55439/edx_test.*")
class RegionalScalePostgresTest {
    private static final String USER = "edxtest";
    private static final int WORKERS = 4;
    private static final int PLAYERS = 192;
    private static final int ROUNDS = 40;
    private static final BigDecimal START = new BigDecimal("100.00");
    private static final BigDecimal PAYMENT = new BigDecimal("1.00");

    @Test
    void parallelRegionalPaymentsReplayAndHandoffConserveEveryAccount() throws Exception {
        String database = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_scale_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(database, USER, "");
             var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + schema);
        }
        List<Worker> workers = new ArrayList<>();
        try {
            String url = database + (database.contains("?") ? "&" : "?") + "currentSchema=" + schema;
            Map<UUID, FencedPlayerWrite> authority = new ConcurrentHashMap<>();
            var api = mock(DravoraMultiRegionApi.class);
            when(api.authority()).thenReturn(player -> Optional.ofNullable(authority.get(player)));
            var config = config();
            for (int index = 0; index < WORKERS; index++) {
                String id = "scale-worker-" + index;
                var ledger = new RegionalLedger(url, USER, "");
                var queue = new PlayerWriteQueue();
                workers.add(new Worker(id, ledger, queue, new RegionalEconomy(api, id, config, ledger, queue)));
            }

            List<Account> accounts = new ArrayList<>();
            Map<UUID, Integer> owner = new HashMap<>();
            for (int index = 0; index < PLAYERS; index++) {
                var account = new Account(UUID.randomUUID(), "Scale" + index);
                int worker = index % WORKERS;
                accounts.add(account);
                owner.put(account.id(), worker);
                authority.put(account.id(), new FencedPlayerWrite(UUID.randomUUID(),
                        workers.get(worker).id(), "scale-" + worker, 1, 0));
                assertTrue(workers.get(worker).economy().change(null, UUID.randomUUID(), Action.SET,
                        account, null, START).get(10, TimeUnit.SECONDS).successful());
            }

            long start = System.nanoTime();
            int replayCount = 0;
            int handoffCount = 0;
            for (int round = 0; round < ROUNDS; round++) {
                List<CompletableFuture<Transaction>> pending = new ArrayList<>();
                List<UUID> operations = new ArrayList<>();
                for (int index = 0; index < accounts.size(); index++) {
                    var from = accounts.get(index);
                    var to = accounts.get((index + 1) % PLAYERS);
                    UUID operation = UUID.randomUUID();
                    operations.add(operation);
                    pending.add(workers.get(owner.get(from.id())).economy().change(from.id(), operation,
                            Action.TRANSFER, from, to, PAYMENT));
                }
                awaitSuccessful(pending);

                if (round == 9) {
                    var first = accounts.getFirst();
                    var second = accounts.get(1);
                    assertTrue(workers.get(owner.get(first.id())).economy().change(first.id(), operations.getFirst(),
                            Action.TRANSFER, first, second, PAYMENT).get(10, TimeUnit.SECONDS).successful());
                    // A single replay must conserve both accounts before other replays could mask a duplicate.
                    assertEquals(START, workers.get(owner.get(first.id())).economy().balance(first.id()));
                    assertEquals(START, workers.get(owner.get(second.id())).economy().balance(second.id()));
                    replayCount++;
                    List<CompletableFuture<Transaction>> replays = new ArrayList<>();
                    for (int index = 1; index < PLAYERS; index++) {
                        var from = accounts.get(index);
                        var to = accounts.get((index + 1) % PLAYERS);
                        replays.add(workers.get(owner.get(from.id())).economy().change(from.id(), operations.get(index),
                                Action.TRANSFER, from, to, PAYMENT));
                    }
                    awaitSuccessful(replays);
                    replayCount += replays.size();
                }
                if (round == 19) {
                    for (int group = 0; group < PLAYERS / 8; group++) {
                        int index = group * 8 + group % WORKERS;
                        var account = accounts.get(index);
                        int former = owner.get(account.id());
                        int next = (former + 1) % WORKERS;
                        Worker destination = workers.get(next);
                        var restored = new PlayerDataRestoreContext(UUID.randomUUID(), UUID.randomUUID(),
                                destination.id(), "scale-" + next, 1, 2);
                        destination.ledger().restore(account.id(), restored);
                        authority.put(account.id(), restored.authority());
                        owner.put(account.id(), next);
                        assertThrows(ExecutionException.class, () -> workers.get(former).economy()
                                .change(account.id(), UUID.randomUUID(), Action.TRANSFER, account,
                                        accounts.get(1), PAYMENT).get(10, TimeUnit.SECONDS));
                        handoffCount++;
                    }
                }
            }

            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            for (Account account : accounts) assertEquals(START, workers.get(owner.get(account.id())).economy().balance(account.id()));
            try (var connection = DriverManager.getConnection(url, USER, "");
                 var statement = connection.createStatement();
                 var rows = statement.executeQuery("""
                         SELECT count(*), count(DISTINCT id), sum(CAST(amount AS NUMERIC)),
                                count(*) FILTER (WHERE successful=1)
                         FROM edx_transactions WHERE action='TRANSFER'
                         """)) {
                assertTrue(rows.next());
                assertEquals((long) PLAYERS * ROUNDS, rows.getLong(1));
                assertEquals(rows.getLong(1), rows.getLong(2));
                assertEquals(0, PAYMENT.multiply(BigDecimal.valueOf((long) PLAYERS * ROUNDS))
                        .compareTo(rows.getBigDecimal(3)));
                assertEquals(rows.getLong(1), rows.getLong(4));
            }
            assertEquals(100, workers.getFirst().economy().top(100).size());
            assertEquals(PLAYERS, replayCount);
            assertEquals(PLAYERS / 8, handoffCount);
            System.out.printf("Regional scale: workers=%d players=%d payments=%d replayed=%d handoffs=%d elapsedMillis=%d%n",
                    WORKERS, PLAYERS, ROUNDS * PLAYERS, replayCount, handoffCount, elapsedMillis);
        } finally {
            for (Worker worker : workers.reversed()) worker.close();
            try (var connection = DriverManager.getConnection(database, USER, "");
                 var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }

    private static void awaitSuccessful(List<CompletableFuture<Transaction>> pending) throws Exception {
        CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new)).get(60, TimeUnit.SECONDS);
        for (var result : pending) assertTrue(result.join().successful(), result.join().error());
    }

    private static ConfigurationManager config() {
        var result = mock(ConfigurationManager.class);
        var economy = new YamlConfiguration();
        when(result.file("modules/economy/config.yml")).thenReturn(economy);
        when(result.fileSnapshot("modules/economy/config.yml"))
                .thenReturn(new ConfigurationManager.FileSnapshot(0, economy));
        when(result.file(PlayerPreferences.CONFIG)).thenReturn(new YamlConfiguration());
        return result;
    }

    private record Worker(String id, RegionalLedger ledger, PlayerWriteQueue queue,
                          RegionalEconomy economy) implements AutoCloseable {
        @Override public void close() {
            try {
                queue.close();
            } finally {
                try {
                    economy.close();
                } finally {
                    ledger.close();
                }
            }
        }
    }
}
