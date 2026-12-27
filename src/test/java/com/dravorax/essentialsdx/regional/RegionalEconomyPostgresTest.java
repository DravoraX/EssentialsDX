package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dravora.multiregion.api.DravoraMultiRegionApi;
import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravora.multiregion.api.player.PlayerDataRestoreContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.SqlEconomyLedger.Account;
import com.dravorax.essentialsdx.economy.SqlEconomyLedger.Action;
import com.dravorax.essentialsdx.settings.PlayerPreferences;
import com.dravorax.essentialsdx.settings.Preference;
import com.dravorax.essentialsdx.settings.RegionalPreferenceStore;
import java.math.BigDecimal;
import java.sql.DriverManager;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1:55439/edx_test.*")
class RegionalEconomyPostgresTest {
    private static final String USER = "edxtest";
    private static final BigDecimal TEN = new BigDecimal("10.00");

    @Test void balanceReadsDoNotCreateAccountsAndWritesShareFundsAcrossTwoWorkers() throws Exception {
        String url = isolated();
        var source = account("Source");
        var target = account("Target");
        var configs = config();
        var oldWrite = new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 2, 1);
        try (var first = new RegionalLedger(url, USER, ""); var other = new RegionalLedger(url, USER, "");
             var left = new PlayerWriteQueue(); var right = new PlayerWriteQueue();
             var eu = new RegionalEconomy(api(source, oldWrite), "eu-worker", configs, first, left);
             var sa = new RegionalEconomy(api(source, oldWrite), "sa-worker", configs, other, right)) {
            initializePreferences(first);
            assertEquals(0, eu.balance(source.id()).signum());
            assertTrue(sa.top(10).isEmpty());

            assertTrue(sa.change(null, UUID.randomUUID(), Action.DEPOSIT, source, null, TEN).get().successful());
            UUID payment = UUID.randomUUID();
            BigDecimal amount = new BigDecimal("2.50");
            var credited = eu.change(source.id(), payment, Action.TRANSFER, source, target, amount).get();
            assertTrue(credited.successful());
            assertEquals(credited, eu.change(source.id(), payment, Action.TRANSFER, source, target, amount).get());
            assertEquals(new BigDecimal("7.50"), sa.balance(source.id()));
            assertEquals(amount, sa.balance(target.id()));

            other.restore(source.id(), new PlayerDataRestoreContext(UUID.randomUUID(), UUID.randomUUID(),
                    "sa-worker", "sa", 2, 3));
            assertThrows(ExecutionException.class,
                    () -> eu.change(source.id(), UUID.randomUUID(), Action.TRANSFER, source, target, amount).get());
            assertEquals(new BigDecimal("7.50"), sa.balance(source.id()));
            assertEquals(amount, sa.balance(target.id()));
        }
    }

    @Test void pendingPrivacyChangeSerializesPaymentAndDeclinedReceiptSurvivesOptIn() throws Exception {
        String url = isolated();
        var sender = account("Sender");
        var receiver = account("Receiver");
        var auth = new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 2, 1);
        var recipientAuth = new FencedPlayerWrite(UUID.randomUUID(), "sa-worker", "sa", 2, 1);
        try (var first = new RegionalLedger(url, USER, ""); var other = new RegionalLedger(url, USER, "");
             var writes = new PlayerWriteQueue(); var remote = new PlayerWriteQueue();
             var economy = new RegionalEconomy(api(sender, auth), "eu-worker", config(), first, writes)) {
            initializePreferences(first);
            assertTrue(economy.change(null, UUID.randomUUID(), Action.SET, sender, null, TEN).get().successful());
            var prepared = new CountDownLatch(1);
            var commit = new CountDownLatch(1);
            var optOut = remote.submit(receiver.id(), () -> other.transaction(connection -> {
                RegionalLedger.fence(connection, receiver.id(), recipientAuth);
                RegionalEconomy.lockPaymentPolicy(connection, receiver.id());
                assertTrue(RegionalPreferenceStore.change(connection, receiver.id(), Preference.PAYMENTS,
                        true, false, true).applied());
                prepared.countDown();
                try {
                    assertTrue(commit.await(4, TimeUnit.SECONDS));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
                return null;
            }));
            var id = UUID.randomUUID();
            assertTrue(prepared.await(5, TimeUnit.SECONDS));
            var payment = economy.change(sender.id(), id, Action.TRANSFER, sender, receiver, TEN);
            try {
                assertThrows(TimeoutException.class, () -> payment.get(200, TimeUnit.MILLISECONDS));
            } finally {
                commit.countDown();
            }
            optOut.get(5, TimeUnit.SECONDS);
            var declined = payment.get(5, TimeUnit.SECONDS);
            assertFalse(declined.successful());
            assertEquals(RegionalEconomy.PAYMENTS_DISABLED, declined.error());
            assertEquals(TEN, economy.balance(sender.id()));
            assertEquals(1, economy.top(10).size());

            other.transaction(connection -> {
                RegionalLedger.fence(connection, receiver.id(), recipientAuth);
                RegionalEconomy.lockPaymentPolicy(connection, receiver.id());
                assertTrue(RegionalPreferenceStore.change(connection, receiver.id(), Preference.PAYMENTS,
                        false, true, true).applied());
                return null;
            });
            assertEquals(declined, economy.change(sender.id(), id, Action.TRANSFER, sender, receiver, TEN).get());
            assertTrue(economy.change(sender.id(), UUID.randomUUID(), Action.TRANSFER, sender, receiver, TEN).get().successful());
            assertEquals(TEN, economy.balance(receiver.id()));
            assertEquals(0, economy.balance(sender.id()).signum());
        }
    }

    private static Account account(String name) { return new Account(UUID.randomUUID(), name); }

    private static ConfigurationManager config() {
        var configs = mock(ConfigurationManager.class);
        var economy = new YamlConfiguration();
        var settings = new YamlConfiguration();
        when(configs.file("modules/economy/config.yml")).thenReturn(economy);
        when(configs.fileSnapshot("modules/economy/config.yml"))
                .thenReturn(new ConfigurationManager.FileSnapshot(0, economy));
        when(configs.file(PlayerPreferences.CONFIG)).thenReturn(settings);
        return configs;
    }

    private static DravoraMultiRegionApi api(Account actor, FencedPlayerWrite authority) {
        var api = mock(DravoraMultiRegionApi.class);
        when(api.authority()).thenReturn(player -> player.equals(actor.id()) ? Optional.of(authority) : Optional.empty());
        return api;
    }

    private static void initializePreferences(RegionalLedger ledger) {
        ledger.transaction(connection -> {
            RegionalPreferenceStore.initialize(connection);
            return null;
        });
    }

    private static String isolated() throws Exception {
        String url = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_reg_economy_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(url, USER, ""); var sql = connection.createStatement()) {
            sql.execute("CREATE SCHEMA " + schema);
        }
        return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
    }
}
