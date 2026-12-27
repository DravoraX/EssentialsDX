package com.dravorax.essentialsdx.moderation;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

/** Disposable subprocess only. Exits without shutdown hooks or connection.close(). */
public final class ModerationCrashProbe {
    private ModerationCrashProbe() { }
    public static void main(String[] args) throws Exception {
        Path database = Path.of(args[0]); UUID id = UUID.fromString(args[1]);
        var ledger = new ModerationLedger(database);
        ledger.notificationPolicy(() -> new com.dravorax.essentialsdx.discord.ModerationNoticePolicy(
                "a".repeat(64), true, true, 1000, 86400, 12, "Crash fixture"));
        var record = new PunishmentRecord(id, id, "CrashFixture", UUID.randomUUID(), "Staff", PunishmentType.MUTE,
                "Crash durability probe", 0, 1, 0, "", "", true, 0, "");
        ledger.commit(List.of(record), "ISSUE");
        var report = new CaseRecord(id, id, record.staffId(), "Reporter", "Crash case report", "OPEN", "", "", "", 1, 1, 1);
        ledger.saveCase(report, report.reporterId(), report.reporterName(), "REPORT", report.reason());
        if (args[2].equals("archived")) {
            ledger.commit(List.of(record.revoked("Owner", 2)), "REVOKE");
            ledger.archive(List.of(new HistoryArchive(id, UUID.randomUUID(), id, record.staffId(), "Owner", "Reviewed appeal", 3)));
        }
        if (args[2].equals("reserved") || args[2].equals("acknowledged")) {
            var notice = ledger.claimNotice(new com.dravorax.essentialsdx.discord.ModerationNoticePolicy(
                    "a".repeat(64), true, true, 1000, 86400, 12, "Fixture"), System.currentTimeMillis(), 30000).orElseThrow();
            if (args[2].equals("acknowledged")) ledger.completeNotice(notice, 204, System.currentTimeMillis() + 30000);
        }
        if (args[2].equals("uncommitted")) {
            var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + database);
            connection.setAutoCommit(false);
            try (var sql = connection.prepareStatement("UPDATE edx_punishments SET payload=? WHERE id=?")) {
                sql.setString(1, PunishmentCodec.encode(List.of(record.revoked("Uncommitted", 2))));
                sql.setString(2, id.toString()); sql.executeUpdate();
            }
            com.dravorax.essentialsdx.discord.ModerationOutbox.enqueue(connection,
                    new com.dravorax.essentialsdx.discord.ModerationNoticePolicy("a".repeat(64), true, true, 1000, 86400, 12, "Fixture"),
                    id, "UNCOMMITTED", false, System.currentTimeMillis());
        }
        Runtime.getRuntime().halt(0);
    }
}
