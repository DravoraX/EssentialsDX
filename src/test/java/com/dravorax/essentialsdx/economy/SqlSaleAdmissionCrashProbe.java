package com.dravorax.essentialsdx.economy;

import java.math.BigDecimal;
import java.util.UUID;

/** Child-JVM crash probe, never packaged in the runtime plugin. */
public final class SqlSaleAdmissionCrashProbe {
    public static void main(String[] args) throws Exception {
        var ledger = new SqlEconomyLedger("jdbc:sqlite:" + args[0], "", "", 1);
        UUID owner = UUID.fromString(args[1]); String stage = args[2];
        if (stage.equals("BEFORE_COMMIT")) {
            var field = SqlEconomyLedger.class.getDeclaredField("pool"); field.setAccessible(true);
            var pool = (com.zaxxer.hikari.HikariDataSource) field.get(ledger);
            try (var connection = pool.getConnection(); var sql = connection.createStatement()) {
                org.sqlite.Function.create(connection.unwrap(org.sqlite.SQLiteConnection.class), "edx_admission_crash", new org.sqlite.Function() {
                    @Override protected void xFunc() { Runtime.getRuntime().halt(0); }
                });
                sql.execute("CREATE TRIGGER admission_crash AFTER INSERT ON edx_sales BEGIN SELECT edx_admission_crash(); END");
            }
        } else if (!stage.equals("AFTER_COMMIT")) throw new AssertionError("Unknown crash stage");
        if (!ledger.prepareSaleIfIdle(new SqlEconomyLedger.SaleRecord(UUID.randomUUID(), owner,
                "AdmissionCrash", "items: []", BigDecimal.ONE, "PREPARED"))) throw new AssertionError("Reservation refused");
        if (stage.equals("BEFORE_COMMIT")) throw new AssertionError("Fault injection not reached");
        Runtime.getRuntime().halt(0);
    }
}
