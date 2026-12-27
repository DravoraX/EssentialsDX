package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.moderation.CasePage;
import com.dravorax.essentialsdx.moderation.CaseRecord;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Shared cases and append-only audit events. Callers provide owner-thread authorization before dispatch to SQL. */
final class RegionalCaseStore {
    private static final UUID CONSOLE = new UUID(0, 0);
    private static final int CONSOLE_REPORT_LOCK = 1942218505;
    private static final Set<String> ACTIONS = Set.of("ASSIGN", "NOTE", "EVIDENCE", "APPEAL", "CLOSE", "REOPEN");
    private static final String COLUMNS = "id,target_id,reporter_id,reporter_name,reason,status,assignee,evidence,appeal,created_at,updated_at,revision";

    private final RegionalLedger ledger;

    RegionalCaseStore(RegionalLedger ledger) {
        this.ledger = ledger;
    }

    static void initialize(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_case (
                        id UUID PRIMARY KEY, target_id UUID NOT NULL, reporter_id UUID NOT NULL,
                        reporter_name VARCHAR(64) NOT NULL, reason VARCHAR(1000) NOT NULL,
                        status TEXT NOT NULL CHECK (status IN ('OPEN','CLOSED')),
                        assignee UUID, evidence VARCHAR(2000) NOT NULL, appeal VARCHAR(1000) NOT NULL,
                        created_at TIMESTAMPTZ NOT NULL, updated_at TIMESTAMPTZ NOT NULL CHECK (updated_at >= created_at),
                        revision INTEGER NOT NULL CHECK (revision > 0), CHECK (reporter_id <> target_id))
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_case_event (
                        case_id UUID NOT NULL REFERENCES edx_region_case(id), sequence INTEGER NOT NULL CHECK (sequence > 0),
                        action TEXT NOT NULL CHECK (action IN ('REPORT','ASSIGN','NOTE','EVIDENCE','APPEAL','CLOSE','REOPEN')),
                        actor_id UUID NOT NULL, actor_name VARCHAR(64) NOT NULL, detail VARCHAR(2000) NOT NULL,
                        created_at TIMESTAMPTZ NOT NULL, PRIMARY KEY (case_id, sequence))
                    """);
            statement.execute("CREATE INDEX IF NOT EXISTS edx_region_case_report_rate ON edx_region_case(reporter_id,created_at DESC)");
            statement.execute("CREATE INDEX IF NOT EXISTS edx_region_case_latest ON edx_region_case(updated_at DESC,id)");
            statement.execute("CREATE INDEX IF NOT EXISTS edx_region_case_status_latest ON edx_region_case(status,updated_at DESC,id)");
        }
    }

    CaseRecord report(CaseRecord report, int maximum, long windowMillis, FencedPlayerWrite authority,
                      BooleanSupplier valid) {
        if (maximum < 1 || maximum > 100 || windowMillis < 1_000 || windowMillis > 86_400_000)
            throw new IllegalArgumentException("Invalid report rate limit");
        if (report.reporterId().equals(report.targetId()) || report.targetId().equals(CONSOLE)
                || report.revision() != 1 || !report.status().equals("OPEN") || !report.assignee().isEmpty()
                || !report.evidence().isEmpty() || !report.appeal().isEmpty())
            throw new IllegalArgumentException("Invalid report draft");
        return ledger.transaction(connection -> {
            connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            requireValid(valid);
            fenceActor(connection, report.reporterId(), authority);
            if (report.reporterId().equals(CONSOLE)) {
                try (var lock = connection.prepareStatement("SELECT pg_advisory_xact_lock(?)")) {
                    lock.setInt(1, CONSOLE_REPORT_LOCK);
                    lock.execute();
                }
            }
            requireValid(valid);
            var found = caseById(connection, report.id(), false);
            if (found.isPresent()) {
                var existing = found.get();
                if (!existing.targetId().equals(report.targetId()) || !existing.reporterId().equals(report.reporterId())
                        || !existing.reporterName().equals(report.reporterName()) || !existing.reason().equals(report.reason()))
                    throw new ModerationDeniedException("Case ID already exists with different details.");
                requireValid(valid);
                return existing;
            }

            // Measure the window after taking the reporter lock so all workers observe the same admission order.
            long now = databaseTime(connection);
            checkReportLimit(connection, report.reporterId(), maximum, windowMillis, now);
            var record = new CaseRecord(report.id(), report.targetId(), report.reporterId(), report.reporterName(),
                    report.reason(), "OPEN", "", "", "", now, now, 1);
            try (var insert = connection.prepareStatement("""
                    INSERT INTO edx_region_case(id,target_id,reporter_id,reporter_name,reason,status,assignee,
                        evidence,appeal,created_at,updated_at,revision)
                    VALUES (?,?,?,?,?,'OPEN',NULL,'','',?,?,1) ON CONFLICT(id) DO NOTHING
                    """)) {
                insert.setObject(1, record.id());
                insert.setObject(2, record.targetId());
                insert.setObject(3, record.reporterId());
                insert.setString(4, record.reporterName());
                insert.setString(5, record.reason());
                insert.setTimestamp(6, new Timestamp(now));
                insert.setTimestamp(7, new Timestamp(now));
                if (insert.executeUpdate() != 1) throw new ModerationDeniedException("Case ID already exists with different details.");
            }
            saveEvent(connection, record, "REPORT", record.reporterId(), record.reporterName(), record.reason());
            requireValid(valid);
            return record;
        });
    }

    Optional<CaseRecord> caseById(UUID id) {
        return ledger.transaction(connection -> caseById(connection, Objects.requireNonNull(id), false));
    }

    CasePage<CaseRecord> casePage(String status, int page, int size) {
        validatePage(page, size);
        if (!Set.of("OPEN", "CLOSED", "ALL").contains(status)) throw new IllegalArgumentException("Invalid case status");
        boolean filtered = !status.equals("ALL");
        String from = " FROM edx_region_case" + (filtered ? " WHERE status=?" : "");
        return ledger.transaction(connection -> {
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            long total;
            try (var count = connection.prepareStatement("SELECT COUNT(*)" + from)) {
                if (filtered) count.setString(1, status);
                try (var rows = count.executeQuery()) {
                    rows.next();
                    total = rows.getLong(1);
                }
            }
            int selectedPage = selectPage(page, total, size);
            var entries = new ArrayList<CaseRecord>(size);
            try (var query = connection.prepareStatement("SELECT " + COLUMNS + from + " ORDER BY updated_at DESC,id LIMIT ? OFFSET ?")) {
                int index = 1;
                if (filtered) query.setString(index++, status);
                query.setInt(index++, size);
                query.setLong(index, (long) selectedPage * size);
                try (var rows = query.executeQuery()) {
                    while (rows.next()) entries.add(record(rows));
                }
            }
            return new CasePage<>(entries, total, selectedPage, size);
        });
    }

    CasePage<CaseRecord.Event> caseEventPage(UUID id, int page, int size) {
        Objects.requireNonNull(id);
        validatePage(page, size);
        return ledger.transaction(connection -> {
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            long total;
            try (var count = connection.prepareStatement("SELECT COUNT(*) FROM edx_region_case_event WHERE case_id=?")) {
                count.setObject(1, id);
                try (var rows = count.executeQuery()) {
                    rows.next();
                    total = rows.getLong(1);
                }
            }
            int selectedPage = selectPage(page, total, size);
            var entries = new ArrayList<CaseRecord.Event>(size);
            try (var query = connection.prepareStatement("""
                    SELECT sequence,action,actor_id,actor_name,detail,created_at FROM edx_region_case_event
                    WHERE case_id=? ORDER BY sequence DESC LIMIT ? OFFSET ?
                    """)) {
                query.setObject(1, id);
                query.setInt(2, size);
                query.setLong(3, (long) selectedPage * size);
                try (var rows = query.executeQuery()) {
                    while (rows.next()) entries.add(new CaseRecord.Event(rows.getLong(1), rows.getString(2),
                            rows.getObject(3, UUID.class), rows.getString(4), rows.getString(5), rows.getTimestamp(6).getTime()));
                }
            }
            return new CasePage<>(entries, total, selectedPage, size);
        });
    }

    CaseRecord updateCase(UUID id, UUID actor, String actorName, String action, String detail, int expectedRevision,
                          FencedPlayerWrite authority, BooleanSupplier valid) {
        Objects.requireNonNull(id);
        if (expectedRevision < 0) throw new IllegalArgumentException("Invalid case review revision");
        if (!ACTIONS.contains(action)) throw new IllegalArgumentException("Unsupported case action");
        String safeName = requireText(actorName, 64);
        String safeDetail = requireText(detail, action.equals("EVIDENCE") ? 2000 : 1000);
        if (action.equals("ASSIGN")) UUID.fromString(safeDetail);
        return ledger.transaction(connection -> {
            connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            requireValid(valid);
            fenceActor(connection, actor, authority);
            var current = caseById(connection, id, true).orElseThrow(() -> new ModerationDeniedException("Case not found."));
            requireValid(valid);
            if (expectedRevision > 0 && current.revision() != expectedRevision) throw staleReview();
            var next = current.changed(action, safeDetail, Math.max(current.updatedAt(), databaseTime(connection)));
            try (var update = connection.prepareStatement("""
                    UPDATE edx_region_case SET status=?,assignee=?,evidence=?,appeal=?,updated_at=?,revision=?
                    WHERE id=? AND revision=?
                    """)) {
                update.setString(1, next.status());
                update.setObject(2, next.assignee().isEmpty() ? null : UUID.fromString(next.assignee()));
                update.setString(3, next.evidence());
                update.setString(4, next.appeal());
                update.setTimestamp(5, new Timestamp(next.updatedAt()));
                update.setInt(6, next.revision());
                update.setObject(7, id);
                update.setInt(8, current.revision());
                if (update.executeUpdate() != 1) throw staleReview();
            }
            saveEvent(connection, next, action, actor, safeName, safeDetail);
            requireValid(valid);
            return next;
        });
    }

    private static void checkReportLimit(Connection connection, UUID reporter, int maximum, long window, long now) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT created_at FROM edx_region_case WHERE reporter_id=? AND created_at>?
                ORDER BY created_at DESC LIMIT 1 OFFSET ?
                """)) {
            query.setObject(1, reporter);
            query.setTimestamp(2, new Timestamp(now - window));
            query.setInt(3, maximum - 1);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) return;
                long elapsed = Math.max(0, now - rows.getTimestamp(1).getTime());
                long waitSeconds = (window - elapsed + 999) / 1_000;
                throw new ModerationDeniedException("Report limit reached. Wait " + waitSeconds + "s before sending another report.");
            }
        }
    }

    private static Optional<CaseRecord> caseById(Connection connection, UUID id, boolean lock) throws SQLException {
        try (var query = connection.prepareStatement("SELECT " + COLUMNS + " FROM edx_region_case WHERE id=?" + (lock ? " FOR UPDATE" : ""))) {
            query.setObject(1, id);
            try (var rows = query.executeQuery()) {
                return rows.next() ? Optional.of(record(rows)) : Optional.empty();
            }
        }
    }

    private static CaseRecord record(ResultSet rows) throws SQLException {
        UUID assignee = rows.getObject(7, UUID.class);
        return new CaseRecord(rows.getObject(1, UUID.class), rows.getObject(2, UUID.class), rows.getObject(3, UUID.class),
                rows.getString(4), rows.getString(5), rows.getString(6), assignee == null ? "" : assignee.toString(),
                rows.getString(8), rows.getString(9), rows.getTimestamp(10).getTime(), rows.getTimestamp(11).getTime(), rows.getInt(12));
    }

    private static long databaseTime(Connection connection) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("SELECT clock_timestamp()")) {
            rows.next();
            return rows.getTimestamp(1).getTime();
        }
    }

    private static void saveEvent(Connection connection, CaseRecord record, String action, UUID actor,
                                  String actorName, String detail) throws SQLException {
        try (var insert = connection.prepareStatement("""
                INSERT INTO edx_region_case_event(case_id,sequence,action,actor_id,actor_name,detail,created_at)
                VALUES (?,?,?,?,?,?,?)
                """)) {
            insert.setObject(1, record.id());
            insert.setInt(2, record.revision());
            insert.setString(3, action);
            insert.setObject(4, actor);
            insert.setString(5, actorName);
            insert.setString(6, detail);
            insert.setTimestamp(7, new Timestamp(record.updatedAt()));
            insert.executeUpdate();
        }
    }

    private static void fenceActor(Connection connection, UUID actor, FencedPlayerWrite authority) throws SQLException {
        boolean console = CONSOLE.equals(actor);
        if (actor == null || console != (authority == null))
            throw new ModerationDeniedException("Active staff or player session required.");
        if (!console) RegionalLedger.fence(connection, actor, authority);
    }

    private static String requireText(String value, int maximum) {
        if (value == null || value.isBlank() || value.length() > maximum || value.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid case audit text");
        return value.strip();
    }

    private static void requireValid(BooleanSupplier valid) {
        if (!valid.getAsBoolean()) throw new ModerationDeniedException("Your session or case authorization changed. Review and try again.");
    }

    private static ModerationDeniedException staleReview() {
        return new ModerationDeniedException("Case changed during review. Reopen the case and review it again.");
    }

    private static void validatePage(int page, int size) {
        if (page < 0 || page == Integer.MAX_VALUE || size < 1 || size > 20) throw new IllegalArgumentException("Invalid case page bounds");
    }

    private static int selectPage(int requested, long total, int size) {
        return (int) Math.min(requested, total == 0 ? 0 : (total - 1) / size);
    }
}
