package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.access.AccessRepository;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Shared maintenance policy and receipts. Worker-owned writes are fenced in the policy transaction. */
final class RegionalMaintenanceStore {
    private static final UUID CONSOLE = new UUID(0, 0);
    private static final int MAX_ENTRIES = 10_000;

    record State(boolean active, String reason, long revision) { }
    record Admission(State state, boolean allowlisted) { }
    record Allowlist(List<String> names, long nameCount, long uuidCount) {
        Allowlist { names = List.copyOf(names); }
    }
    record Change(UUID id, State state, boolean changed) { }
    record Actor(UUID id, String name, String ign, FencedPlayerWrite authority) {
        Actor {
            Objects.requireNonNull(id);
            name = visibleText(name, 64);
            if (id.equals(CONSOLE) ? ign != null || authority != null
                    : authority == null || !AccessRepository.validPlayerName(ign))
                throw new IllegalArgumentException("Expected a fenced player or authenticated console");
        }
    }

    private record Entry(String kind, String key) { }

    @FunctionalInterface
    private interface PolicyEdit {
        State apply(Connection connection, State current) throws SQLException;
    }

    private final RegionalLedger ledger;

    RegionalMaintenanceStore(RegionalLedger ledger) {
        this.ledger = ledger;
    }

    static void initialize(Connection connection) throws SQLException {
        try (var sql = connection.createStatement()) {
            sql.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_maintenance_state (
                        id SMALLINT PRIMARY KEY CHECK (id=1), active BOOLEAN NOT NULL,
                        reason VARCHAR(1000) NOT NULL, revision BIGINT NOT NULL CHECK (revision>=0))
                    """);
            sql.execute("""
                    INSERT INTO edx_region_maintenance_state(id,active,reason,revision)
                    VALUES (1,FALSE,'Server maintenance',0) ON CONFLICT (id) DO NOTHING
                    """);
            sql.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_maintenance_allowlist (
                        kind TEXT NOT NULL CHECK (kind IN ('NAME','UUID')), entry VARCHAR(36) NOT NULL,
                        PRIMARY KEY (kind,entry),
                        CHECK ((kind='NAME' AND entry ~ '^[a-z0-9_.-]{1,32}$')
                            OR (kind='UUID' AND entry ~ '^[a-f0-9]{8}-([a-f0-9]{4}-){3}[a-f0-9]{12}$')))
                    """);
            sql.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_maintenance_audit (
                        id UUID PRIMARY KEY, actor_id UUID NOT NULL, actor_name VARCHAR(64) NOT NULL,
                        operation TEXT NOT NULL CHECK (operation IN
                            ('MAINTENANCE_ON','MAINTENANCE_OFF','ALLOW_JOIN_NAME','REMOVE_ALLOW_JOIN_NAME','ALLOW_JOIN','REMOVE_ALLOW_JOIN')),
                        reference VARCHAR(36) NOT NULL, reason VARCHAR(1000) NOT NULL,
                        active BOOLEAN NOT NULL, state_reason VARCHAR(1000) NOT NULL,
                        revision BIGINT NOT NULL CHECK (revision>=0), changed BOOLEAN NOT NULL,
                        created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp())
                    """);
        }
    }

    State status() {
        return ledger.transaction(connection -> state(connection, false));
    }

    Admission admission(UUID player, String name) {
        return ledger.transaction(connection -> readAdmission(connection, player, name));
    }

    /** One read-committed snapshot. The admission query never waits for a policy row lock. */
    static Admission readAdmission(Connection connection, UUID player, String name) throws SQLException {
        Objects.requireNonNull(player);
        try (var query = connection.prepareStatement("""
                SELECT active,reason,revision,
                    EXISTS (SELECT 1 FROM edx_region_maintenance_allowlist WHERE kind='UUID' AND entry=?)
                    OR EXISTS (SELECT 1 FROM edx_region_maintenance_allowlist WHERE kind='NAME' AND entry=?)
                FROM edx_region_maintenance_state WHERE id=1
                """)) {
            query.setString(1, player.toString());
            query.setString(2, AccessRepository.validPlayerName(name) ? name.toLowerCase(Locale.ROOT) : "");
            try (var rows = query.executeQuery()) {
                return new Admission(readState(rows), rows.getBoolean(4));
            }
        }
    }

    Allowlist list() {
        return ledger.transaction(connection -> {
            try (var query = connection.createStatement(); var rows = query.executeQuery("""
                    SELECT COUNT(*) FILTER (WHERE kind='NAME'), COUNT(*) FILTER (WHERE kind='UUID'),
                        ARRAY(SELECT entry FROM edx_region_maintenance_allowlist WHERE kind='NAME' ORDER BY entry LIMIT 100)
                    FROM edx_region_maintenance_allowlist
                    """)) {
                rows.next();
                var names = rows.getArray(3);
                try {
                    return new Allowlist(Arrays.asList((String[]) names.getArray()), rows.getLong(1), rows.getLong(2));
                } finally {
                    names.free();
                }
            }
        });
    }

    Change setMode(UUID operationId, Actor actor, boolean active, String reason,
                   boolean configuredSelfAllowed, BooleanSupplier current) {
        String detail = visibleText(reason, 1_000);
        return mutate(operationId, actor, active ? "MAINTENANCE_ON" : "MAINTENANCE_OFF", "network", detail, current,
                (connection, old) -> {
                    if (active && !actor.id().equals(CONSOLE) && !configuredSelfAllowed
                            && !readAdmission(connection, actor.id(), actor.ign()).allowlisted())
                        throw new ModerationDeniedException("Allow yourself first with /maintenance allow " + actor.ign() + ".");
                    if (active == old.active() && detail.equals(old.reason())) return old;
                    return new State(active, detail, nextRevision(old));
                });
    }

    Change editAllowlist(UUID operationId, Actor actor, String nameOrUuid, boolean allowed, BooleanSupplier current) {
        Entry entry = entry(nameOrUuid);
        String operation = allowed ? "ALLOW_JOIN" : "REMOVE_ALLOW_JOIN";
        if (entry.kind().equals("NAME")) operation += "_NAME";
        String reason = entry.kind().equals("NAME") ? "Explicit in-game-name access change" : "Explicit UUID access change";
        return mutate(operationId, actor, operation, entry.key(), reason, current, (connection, old) -> {
            final int affected;
            String change = allowed
                    ? "INSERT INTO edx_region_maintenance_allowlist(kind,entry) VALUES (?,?) ON CONFLICT DO NOTHING"
                    : "DELETE FROM edx_region_maintenance_allowlist WHERE kind=? AND entry=?";
            try (var statement = connection.prepareStatement(change)) {
                statement.setString(1, entry.kind());
                statement.setString(2, entry.key());
                affected = statement.executeUpdate();
            }
            if (affected == 0) return old;
            if (allowed) {
                try (var query = connection.createStatement();
                     var rows = query.executeQuery("SELECT COUNT(*) FROM edx_region_maintenance_allowlist")) {
                    rows.next();
                    if (rows.getLong(1) > MAX_ENTRIES)
                        throw new ModerationDeniedException("Maintenance allowlist already has 10000 entries.");
                }
            }
            return new State(old.active(), old.reason(), nextRevision(old));
        });
    }

    private Change mutate(UUID id, Actor actor, String operation, String reference, String detail,
                          BooleanSupplier current, PolicyEdit edit) {
        Objects.requireNonNull(id);
        Objects.requireNonNull(actor);
        return ledger.transaction(connection -> {
            requireCurrent(current);
            // All writers take the actor fence first and the policy lock second.
            if (actor.authority() != null) RegionalLedger.fence(connection, actor.id(), actor.authority());
            State old = state(connection, true);
            requireCurrent(current);
            var recorded = receipt(connection, id, actor.id(), operation, reference, detail);
            if (recorded != null) return recorded;
            State next = edit.apply(connection, old);
            boolean changed = !next.equals(old);
            if (changed) {
                try (var update = connection.prepareStatement("""
                        UPDATE edx_region_maintenance_state SET active=?,reason=?,revision=? WHERE id=1
                        """)) {
                    update.setBoolean(1, next.active());
                    update.setString(2, next.reason());
                    update.setLong(3, next.revision());
                    update.executeUpdate();
                }
            }
            try (var insert = connection.prepareStatement("""
                    INSERT INTO edx_region_maintenance_audit
                        (id,actor_id,actor_name,operation,reference,reason,active,state_reason,revision,changed)
                    VALUES (?,?,?,?,?,?,?,?,?,?)
                    """)) {
                insert.setObject(1, id);
                insert.setObject(2, actor.id());
                insert.setString(3, actor.name());
                insert.setString(4, operation);
                insert.setString(5, reference);
                insert.setString(6, detail);
                insert.setBoolean(7, next.active());
                insert.setString(8, next.reason());
                insert.setLong(9, next.revision());
                insert.setBoolean(10, changed);
                insert.executeUpdate();
            }
            requireCurrent(current);
            return new Change(id, next, changed);
        });
    }

    private static Change receipt(Connection connection, UUID id, UUID actor, String operation, String reference,
                                  String detail) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT active,state_reason,revision,changed,actor_id,operation,reference,reason
                FROM edx_region_maintenance_audit WHERE id=?
                """)) {
            query.setObject(1, id);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) return null;
                if (!actor.equals(rows.getObject(5, UUID.class)) || !operation.equals(rows.getString(6))
                        || !reference.equals(rows.getString(7)) || !detail.equals(rows.getString(8)))
                    throw new ModerationDeniedException("Maintenance operation ID already exists with different details.");
                return new Change(id, new State(rows.getBoolean(1), rows.getString(2), rows.getLong(3)), rows.getBoolean(4));
            }
        }
    }

    private static State state(Connection connection, boolean lock) throws SQLException {
        try (var query = connection.createStatement();
             var rows = query.executeQuery("SELECT active,reason,revision FROM edx_region_maintenance_state WHERE id=1"
                     + (lock ? " FOR UPDATE" : ""))) {
            return readState(rows);
        }
    }

    private static State readState(ResultSet rows) throws SQLException {
        if (!rows.next()) throw new SQLException("Missing shared maintenance state");
        return new State(rows.getBoolean(1), rows.getString(2), rows.getLong(3));
    }

    private static long nextRevision(State previous) {
        return Math.incrementExact(previous.revision());
    }

    private static Entry entry(String value) {
        Objects.requireNonNull(value);
        try {
            String uuid = UUID.fromString(value).toString();
            if (uuid.equalsIgnoreCase(value)) return new Entry("UUID", uuid);
        } catch (IllegalArgumentException ignored) {
            // An IGN does not need a matching UUID or a previously seen player.
        }
        if (!AccessRepository.validPlayerName(value))
            throw new IllegalArgumentException("Use a valid in-game name or full UUID");
        return new Entry("NAME", value.toLowerCase(Locale.ROOT));
    }

    private static String visibleText(String text, int maximum) {
        if (text == null || text.isBlank() || text.length() > maximum || text.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Enter text of 1.." + maximum + " visible characters");
        return text.strip();
    }

    private static void requireCurrent(BooleanSupplier current) {
        if (!current.getAsBoolean())
            throw new ModerationDeniedException("Your session or maintenance authorization changed. Run the command again.");
    }
}

