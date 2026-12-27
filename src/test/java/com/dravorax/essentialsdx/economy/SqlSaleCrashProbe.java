package com.dravorax.essentialsdx.economy;

import java.math.BigDecimal;
import java.util.UUID;

/** Child-JVM fault injection only. No crash switch or test hook is included in the plugin. */
public final class SqlSaleCrashProbe {
    public static void main(String[] args) throws Exception {
        var ledger = new SqlEconomyLedger("jdbc:sqlite:" + args[0], "", "", 1);
        UUID id = UUID.fromString(args[1]);
        var seller = new SqlEconomyLedger.Account(UUID.fromString(args[2]), "CrashSeller");
        String stage = args[3];
        ledger.prepareSale(new SqlEconomyLedger.SaleRecord(id, seller.id(), seller.name(), "items: []",
                new BigDecimal("12.34"), "PREPARED"));
        if (stage.equals("PREPARED")) Runtime.getRuntime().halt(0);
        ledger.saleState(id, "DEBIT_INTENT");
        if (stage.equals("DEBIT_INTENT")) Runtime.getRuntime().halt(0);
        ledger.saleState(id, "ITEMS_SAVED");
        if (stage.equals("ITEMS_SAVED")) Runtime.getRuntime().halt(0);
        if (stage.equals("LEGACY_CREDIT")) {
            ledger.mutate(id, SqlEconomyLedger.Action.DEPOSIT, seller, null, new BigDecimal("12.34"),
                    BigDecimal.ZERO, new BigDecimal("1000"));
            Runtime.getRuntime().halt(0);
        }
        if (stage.equals("BEFORE_COMMIT")) {
            // Access the single test pool connection to register a SQLite fault function. This
            // kills the JVM from the real completion UPDATE, after credit but before SQL commit.
            var field = SqlEconomyLedger.class.getDeclaredField("pool");
            field.setAccessible(true);
            var pool = (com.zaxxer.hikari.HikariDataSource) field.get(ledger);
            try (var connection = pool.getConnection(); var sql = connection.createStatement()) {
                org.sqlite.Function.create(connection.unwrap(org.sqlite.SQLiteConnection.class), "edx_test_crash", new org.sqlite.Function() {
                    @Override protected void xFunc() { Runtime.getRuntime().halt(0); }
                });
                sql.execute("CREATE TRIGGER test_crash_completion AFTER UPDATE OF state ON edx_sales "
                        + "WHEN NEW.state='COMPLETE' BEGIN SELECT edx_test_crash(); END");
            }
        }
        ledger.completeSale(id, BigDecimal.ZERO, new BigDecimal("1000"));
        if (stage.equals("BEFORE_COMMIT")) throw new AssertionError("Crash injection was not reached");
        if (!stage.equals("COMPLETE")) throw new AssertionError("Unknown test stage");
        Runtime.getRuntime().halt(0);
    }
}
