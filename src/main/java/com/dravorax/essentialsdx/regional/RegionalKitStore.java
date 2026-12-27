package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.kits.storage.KitLedger;
import com.dravorax.essentialsdx.kits.storage.KitLedger.Payload;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Shared kit ownership. Escrow changes only after an exact origin-worker native delivery receipt. */
final class RegionalKitStore {
    private static final int MAX_BATCH = KitLedger.MAX_KIT_ITEMS;
    // The internal identifier is deliberately outside the public kit identifier grammar.
    private static final String STARTER_ID = "!first-join-supplies";
    private static final long MAX_COOLDOWN_MILLIS = 31_536_000_000L;
    private static final int MAX_CLAIMS = 1_000_000;
    private static final BigDecimal MAX_PRICE = new BigDecimal("1000000000");
    private final RegionalLedger ledger;
    private final String worker;

    record CatalogVersion(long epoch, String digest) {
        CatalogVersion {
            if (epoch < 1 || digest == null || !digest.matches("[a-f0-9]{64}"))
                throw new IllegalArgumentException("Invalid regional kit catalog identity");
        }
    }

    record Grant(UUID operation, UUID player, String kit, int tier, long cooldownMillis, int claimLimit,
                 int capacity, List<Payload> items, CatalogVersion catalog, BigDecimal price) {
        Grant {
            Objects.requireNonNull(operation);
            Objects.requireNonNull(player);
            requireKit(kit);
            requirePrice(price);
            Objects.requireNonNull(catalog);
            items = List.copyOf(items);
            if (tier < 1 || tier > 5 || cooldownMillis < 0 || cooldownMillis > MAX_COOLDOWN_MILLIS
                    || claimLimit < 0 || claimLimit > MAX_CLAIMS
                    || capacity < MAX_BATCH || capacity > KitLedger.MAX_QUEUE_ITEMS
                    || items.isEmpty() || items.size() > MAX_BATCH || bytes(items) > KitLedger.MAX_GRANT_BYTES)
                throw new IllegalArgumentException("Invalid regional kit grant");
        }
    }

    record Queued(long id, Payload payload) {
        Queued {
            if (id < 1) throw new IllegalArgumentException("Invalid kit escrow item");
            Objects.requireNonNull(payload);
        }
    }

    /** A null remainder consumes the entire stack. The original stays in escrow until confirmation. */
    record Change(Queued original, Payload remainder) {
        Change {
            Objects.requireNonNull(original);
            if (remainder != null && (original.payload.slot() != remainder.slot() || original.payload.equals(remainder)))
                throw new IllegalArgumentException("Invalid kit escrow remainder");
        }
    }

    enum NativeKind { DELIVERY, EXPERIENCE }

    record Pending(UUID operation, UUID player, String worker, UUID session, long token, NativeKind kind) {
        Pending(UUID operation, UUID player, String worker, UUID session, long token) {
            this(operation, player, worker, session, token, NativeKind.DELIVERY);
        }
    }

    record Abandonment(UUID operation, UUID player, String worker, String reason, int quarantinedStacks, int xpLevels) {
        Abandonment(UUID operation, UUID player, String worker, String reason, int quarantinedStacks) {
            this(operation, player, worker, reason, quarantinedStacks, 0);
        }
    }

    enum Reason { COOLDOWN, CAPACITY, BUSY, STATE, TIER, CLAIM_LIMIT, FUNDS, CATALOG }

    static final class Rejected extends IllegalStateException {
        private static final long serialVersionUID = 1L;
        private final Reason reason;

        Rejected(Reason reason, String message) {
            super(message);
            this.reason = reason;
        }

        Reason reason() { return reason; }
    }

    /** Must use the supplied transaction, leaving the caller responsible for commit and rollback. */
    @FunctionalInterface
    interface Charge {
        boolean debit(Connection connection, UUID operation, BigDecimal amount) throws SQLException;
    }

    private record KitState(int tier, long cooldownUntil, long claims) { }
    private record Escrow(int count, int bytes) { }
    private record Receipt(Pending origin, String state, int items) { }
    private record Experience(String kit, int tier, int levels) { }
    private record AppliedChange(long id, byte[] remainder) { }

    RegionalKitStore(RegionalLedger ledger, String worker) {
        this.ledger = Objects.requireNonNull(ledger);
        this.worker = Objects.requireNonNull(worker);
        ledger.transaction(connection -> {
            try (var sql = connection.createStatement()) {
                sql.execute("SELECT pg_advisory_xact_lock(1942218510)");
                sql.execute("""
                        CREATE TABLE IF NOT EXISTS edx_region_kit_catalog (
                            singleton SMALLINT PRIMARY KEY CHECK(singleton=1),
                            epoch BIGINT NOT NULL CHECK(epoch>0),
                            digest VARCHAR(64) NOT NULL
                        )
                        """);
                sql.execute("""
                        CREATE TABLE IF NOT EXISTS edx_region_kit_state (
                            player_id UUID NOT NULL, kit VARCHAR(32) NOT NULL,
                            tier INTEGER NOT NULL CHECK(tier BETWEEN 1 AND 5),
                            cooldown_until BIGINT NOT NULL CHECK(cooldown_until>=0),
                            claims BIGINT NOT NULL CHECK(claims>=0),
                            PRIMARY KEY(player_id,kit)
                        )
                        """);
                sql.execute("""
                        CREATE TABLE IF NOT EXISTS edx_region_kit_operation (
                            id UUID PRIMARY KEY, player_id UUID NOT NULL, kit VARCHAR(32) NOT NULL,
                            kind VARCHAR(7) NOT NULL CHECK(kind IN ('GRANT','UPGRADE')),
                            tier INTEGER NOT NULL CHECK(tier BETWEEN 1 AND 5),
                            fingerprint VARCHAR(64) NOT NULL, price NUMERIC(18,8) NOT NULL CHECK(price>=0),
                            origin_worker VARCHAR(64) NOT NULL, origin_session UUID NOT NULL,
                            origin_token BIGINT NOT NULL CHECK(origin_token>0),
                            created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
                        )
                        """);
                sql.execute("""
                        CREATE TABLE IF NOT EXISTS edx_region_kit_item (
                            id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                            player_id UUID NOT NULL, grant_id UUID NOT NULL REFERENCES edx_region_kit_operation(id),
                            slot SMALLINT NOT NULL CHECK(slot BETWEEN 0 AND 40),
                            payload BYTEA NOT NULL CHECK(octet_length(payload) BETWEEN 1 AND 262144)
                        )
                        """);
                sql.execute("CREATE INDEX IF NOT EXISTS edx_region_kit_item_owner ON edx_region_kit_item(player_id,id)");
                sql.execute("CREATE INDEX IF NOT EXISTS edx_region_kit_item_grant ON edx_region_kit_item(grant_id)");
                sql.execute("""
                        CREATE TABLE IF NOT EXISTS edx_region_kit_delivery (
                            id UUID PRIMARY KEY, player_id UUID NOT NULL,
                            origin_worker VARCHAR(64) NOT NULL, origin_session UUID NOT NULL,
                            origin_token BIGINT NOT NULL CHECK(origin_token>0),
                            item_count INTEGER NOT NULL,
                            CONSTRAINT edx_region_kit_native_count CHECK(item_count BETWEEN 0 AND 41),
                            state VARCHAR(10) NOT NULL CHECK(state IN ('PENDING','COMPLETE','CANCELLED','ABANDONED')),
                            created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
                        )
                        """);
                // A zero-stack receipt reserves a level debit. Older workers can still see and block it.
                sql.execute("""
                        DO $$
                        BEGIN
                            IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='edx_region_kit_delivery'::regclass
                                AND conname='edx_region_kit_native_count') THEN
                                ALTER TABLE edx_region_kit_delivery DROP CONSTRAINT edx_region_kit_delivery_item_count_check;
                                ALTER TABLE edx_region_kit_delivery ADD CONSTRAINT edx_region_kit_native_count
                                    CHECK(item_count BETWEEN 0 AND 41);
                            END IF;
                        END;
                        $$
                        """);
                sql.execute("CREATE UNIQUE INDEX IF NOT EXISTS edx_region_kit_one_pending"
                        + " ON edx_region_kit_delivery(player_id) WHERE state='PENDING'");
                sql.execute("""
                        CREATE TABLE IF NOT EXISTS edx_region_kit_experience (
                            receipt_id UUID PRIMARY KEY REFERENCES edx_region_kit_delivery(id),
                            kit VARCHAR(32) NOT NULL,
                            reviewed_tier INTEGER NOT NULL CHECK(reviewed_tier BETWEEN 1 AND 4),
                            levels INTEGER NOT NULL CHECK(levels BETWEEN 1 AND 1000)
                        )
                        """);
                sql.execute("""
                        CREATE TABLE IF NOT EXISTS edx_region_kit_delivery_change (
                            delivery_id UUID NOT NULL REFERENCES edx_region_kit_delivery(id),
                            item_id BIGINT NOT NULL REFERENCES edx_region_kit_item(id),
                            remainder BYTEA CHECK(octet_length(remainder) BETWEEN 1 AND 262144),
                            PRIMARY KEY(delivery_id,item_id)
                        )
                        """);
                sql.execute("CREATE INDEX IF NOT EXISTS edx_region_kit_change_item ON edx_region_kit_delivery_change(item_id)");
                sql.execute("""
                        CREATE TABLE IF NOT EXISTS edx_region_kit_delivery_abandonment (
                            delivery_id UUID PRIMARY KEY REFERENCES edx_region_kit_delivery(id),
                            actor UUID NOT NULL CHECK(actor='00000000-0000-0000-0000-000000000000'),
                            reason VARCHAR(240) NOT NULL, quarantined_stacks INTEGER NOT NULL,
                            created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
                        )
                        """);
                sql.execute("""
                        CREATE TABLE IF NOT EXISTS edx_region_kit_delivery_quarantine (
                            delivery_id UUID NOT NULL REFERENCES edx_region_kit_delivery_abandonment(delivery_id),
                            item_id BIGINT NOT NULL, grant_id UUID NOT NULL, slot SMALLINT NOT NULL,
                            original BYTEA NOT NULL, planned_remainder BYTEA, PRIMARY KEY(delivery_id,item_id)
                        )
                        """);
            }
            return null;
        });
    }

    void activateCatalog(CatalogVersion version) {
        Objects.requireNonNull(version);
        ledger.transaction(connection -> {
            try (var write = connection.prepareStatement("""
                    INSERT INTO edx_region_kit_catalog(singleton,epoch,digest) VALUES(1,?,?)
                    ON CONFLICT(singleton) DO UPDATE SET epoch=EXCLUDED.epoch,digest=EXCLUDED.digest
                    WHERE edx_region_kit_catalog.epoch<EXCLUDED.epoch RETURNING singleton
                    """)) {
                write.setLong(1, version.epoch());
                write.setString(2, version.digest());
                try (var rows = write.executeQuery()) {
                    if (!rows.next()) checkCatalog(connection, version);
                }
            }
            return null;
        });
    }

    KitLedger.PlayerSnapshot snapshot(UUID player) {
        return ledger.transaction(connection -> {
            var cooldowns = new HashMap<String, Long>();
            var tiers = new HashMap<String, Integer>();
            try (var query = connection.prepareStatement("""
                    SELECT kit,tier,cooldown_until FROM edx_region_kit_state WHERE player_id=?
                    """)) {
                query.setObject(1, player);
                try (var rows = query.executeQuery()) {
                    while (rows.next()) {
                        tiers.put(rows.getString(1), rows.getInt(2));
                        cooldowns.put(rows.getString(1), rows.getLong(3));
                    }
                }
            }
            try (var query = connection.prepareStatement("""
                    SELECT (SELECT COUNT(*) FROM edx_region_kit_item WHERE player_id=? AND grant_id<>?),
                           (SELECT COUNT(*) FROM edx_region_kit_delivery_change c
                            JOIN edx_region_kit_item i ON i.id=c.item_id
                            JOIN edx_region_kit_delivery d ON d.id=c.delivery_id
                            WHERE i.player_id=? AND i.grant_id<>? AND d.state='PENDING')
                    """)) {
                query.setObject(1, player);
                query.setObject(2, starterOperation(player));
                query.setObject(3, player);
                query.setObject(4, starterOperation(player));
                try (var rows = query.executeQuery()) {
                    rows.next();
                    int held = rows.getInt(2);
                    return new KitLedger.PlayerSnapshot(cooldowns, tiers, rows.getInt(1) - held, held);
                }
            }
        });
    }

    private static UUID starterOperation(UUID player) {
        return UUID.nameUUIDFromBytes(("essentialsdx:first-join-supplies:" + player).getBytes(StandardCharsets.UTF_8));
    }

    /** Called inside the first-ever shared profile transaction, already protected by its player fence. */
    static void enqueueStarter(Connection connection, UUID player, FencedPlayerWrite lease, List<Payload> items) throws SQLException {
        if (items.isEmpty() || items.size() > MAX_BATCH || bytes(items) > KitLedger.MAX_GRANT_BYTES)
            throw new IllegalArgumentException("Invalid first-join supplies");
        UUID reference = starterOperation(player);
        String fingerprint = fingerprint(null, BigDecimal.ZERO, 1, 0, 1, items.size(), items);
        if (recordOperation(connection, reference, player, STARTER_ID, "GRANT", 1, fingerprint, BigDecimal.ZERO, lease)) {
            insertItems(connection, player, reference, items);
        }
    }

    private static void insertItems(Connection connection, UUID player, UUID operation, List<Payload> payloads) throws SQLException {
        try (var items = connection.prepareStatement("""
                INSERT INTO edx_region_kit_item(player_id,grant_id,slot,payload) VALUES(?,?,?,?)
                """)) {
            items.setObject(1, player);
            items.setObject(2, operation);
            for (var item : payloads) {
                items.setInt(3, item.slot());
                items.setBytes(4, item.bytes());
                items.addBatch();
            }
            items.executeBatch();
        }
    }

    void grant(Grant grant, FencedPlayerWrite lease, BooleanSupplier current, Charge charge) {
        String fingerprint = fingerprint(grant);
        ledger.transaction(connection -> {
            fence(connection, grant.player(), lease, current);
            checkCatalog(connection, grant.catalog());
            if (!recordOperation(connection, grant.operation(), grant.player(), grant.kit(), "GRANT",
                    grant.tier(), fingerprint, grant.price(), lease)) {
                requireCurrent(current);
                return null;
            }
            requireIdle(connection, grant.player());
            var state = state(connection, grant.player(), grant.kit());
            long now = databaseMillis(connection);
            if (state.tier() != grant.tier()) throw reject(Reason.TIER, "Kit tier changed");
            if (state.cooldownUntil() > now) throw reject(Reason.COOLDOWN, "Kit cooldown is active");
            if (grant.claimLimit() > 0 && state.claims() >= grant.claimLimit())
                throw reject(Reason.CLAIM_LIMIT, "Kit claim limit was reached");
            var escrow = escrow(connection, grant.player());
            if (escrow.count() + grant.items().size() > grant.capacity()
                    || escrow.bytes() + bytes(grant.items()) > KitLedger.MAX_PLAYER_BYTES)
                throw reject(Reason.CAPACITY, "Kit escrow is full");

            requireCurrent(current);
            charge(connection, grant.operation(), grant.price(), charge);
            writeState(connection, grant.player(), grant.kit(), new KitState(state.tier(),
                    now + grant.cooldownMillis(), Math.incrementExact(state.claims())));
            insertItems(connection, grant.player(), grant.operation(), grant.items());
            requireCurrent(current);
            return null;
        });
    }

    void upgrade(UUID operation, UUID player, String kit, int reviewedTier, CatalogVersion catalog, BigDecimal price,
                 FencedPlayerWrite lease, BooleanSupplier current, Charge charge) {
        Objects.requireNonNull(operation);
        Objects.requireNonNull(player);
        requireKit(kit);
        requirePrice(price);
        Objects.requireNonNull(catalog);
        if (reviewedTier < 1 || reviewedTier >= 5) throw new IllegalArgumentException("Invalid reviewed kit tier");
        int tier = reviewedTier + 1;
        String fingerprint = fingerprint(catalog, price, tier, 0, 0, 0, List.of());
        ledger.transaction(connection -> {
            fence(connection, player, lease, current);
            checkCatalog(connection, catalog);
            if (!recordOperation(connection, operation, player, kit, "UPGRADE", tier, fingerprint, price, lease)) {
                requireCurrent(current);
                return null;
            }
            requireIdle(connection, player);
            var state = state(connection, player, kit);
            if (state.tier() != reviewedTier) throw reject(Reason.TIER, "Kit tier changed");
            requireCurrent(current);
            charge(connection, operation, price, charge);
            writeState(connection, player, kit, new KitState(tier, state.cooldownUntil(), state.claims()));
            requireCurrent(current);
            return null;
        });
    }

    void prepareExperience(UUID player, UUID reference, String kit, int reviewedTier, int levels,
                           CatalogVersion catalog, FencedPlayerWrite lease, BooleanSupplier current) {
        Objects.requireNonNull(reference);
        Objects.requireNonNull(catalog);
        requireKit(kit);
        if (reviewedTier < 1 || reviewedTier >= 5 || levels < 1 || levels > 1000)
            throw new IllegalArgumentException("Invalid reviewed kit XP upgrade");
        ledger.transaction(connection -> {
            fence(connection, player, lease, current);
            checkCatalog(connection, catalog);
            requireIdle(connection, player);
            if (state(connection, player, kit).tier() != reviewedTier)
                throw reject(Reason.TIER, "Kit tier changed");
            insertReceipt(connection, player, reference, lease, 0);
            try (var insert = connection.prepareStatement("""
                    INSERT INTO edx_region_kit_experience(receipt_id,kit,reviewed_tier,levels) VALUES(?,?,?,?)
                    """)) {
                insert.setObject(1, reference);
                insert.setString(2, kit);
                insert.setInt(3, reviewedTier);
                insert.setInt(4, levels);
                insert.executeUpdate();
            }
            requireCurrent(current);
            return null;
        });
    }

    /** The caller has verified the exact saved XP receipt. No native XP is ever changed here. */
    void confirmExperience(UUID player, UUID reference, FencedPlayerWrite lease, BooleanSupplier current) {
        ledger.transaction(connection -> {
            fence(connection, player, lease, current);
            var record = receipt(connection, reference);
            requireOrigin(record, player, lease);
            requireKind(record, NativeKind.EXPERIENCE);
            if (record.state().equals("COMPLETE")) {
                requireCurrent(current);
                return null;
            }
            requirePending(record);
            var upgrade = experience(connection, reference);
            var old = state(connection, player, upgrade.kit());
            if (old.tier() != upgrade.tier()) throw reject(Reason.TIER, "Kit XP upgrade tier changed before completion");
            writeState(connection, player, upgrade.kit(), new KitState(old.tier() + 1, old.cooldownUntil(), old.claims()));
            transition(connection, reference, "COMPLETE");
            requireCurrent(current);
            return null;
        });
    }

    List<Queued> queued(UUID player, int limit) {
        if (limit < 1 || limit > MAX_BATCH) throw new IllegalArgumentException("Kit delivery limit must be 1..41");
        return ledger.transaction(connection -> queued(connection, player, limit, false));
    }

    /** Empty Optional means initialization or an existing native receipt is still pending. */
    Optional<List<Queued>> starterQueued(UUID player) {
        return ledger.transaction(connection -> {
            try (var query = connection.prepareStatement("SELECT 1 FROM edx_region_profile WHERE player_id=?")) {
                query.setObject(1, player);
                try (var rows = query.executeQuery()) {
                    if (!rows.next()) return Optional.empty();
                }
            }
            if (pending(connection, player).isPresent()) return Optional.empty();
            return Optional.of(queued(connection, player, MAX_BATCH, true));
        });
    }

    private static List<Queued> queued(Connection connection, UUID player, int limit, boolean starter) throws SQLException {
        var result = new ArrayList<Queued>();
        try (var query = connection.prepareStatement("""
                WITH batch AS (
                    SELECT id,slot,payload FROM edx_region_kit_item
                    WHERE player_id=? AND (grant_id=?)=? AND NOT EXISTS (
                        SELECT 1 FROM edx_region_kit_delivery WHERE player_id=? AND state='PENDING'
                    ) ORDER BY id LIMIT ?
                )
                SELECT id,slot,payload FROM (
                    SELECT *,SUM(octet_length(payload)) OVER (ORDER BY id) AS batch_bytes FROM batch
                ) AS bounded WHERE batch_bytes<=? ORDER BY id
                """)) {
            query.setObject(1, player);
            query.setObject(2, starterOperation(player));
            query.setBoolean(3, starter);
            query.setObject(4, player);
            query.setInt(5, limit);
            query.setInt(6, KitLedger.MAX_GRANT_BYTES);
            try (var rows = query.executeQuery()) {
                while (rows.next()) result.add(new Queued(rows.getLong(1), new Payload(rows.getInt(2), rows.getBytes(3))));
            }
        }
        return List.copyOf(result);
    }

    void prepare(UUID player, UUID receipt, List<Change> proposed, CatalogVersion catalog,
                 FencedPlayerWrite lease, BooleanSupplier current) {
        prepare(player, receipt, proposed, Objects.requireNonNull(catalog), lease, current, false);
    }

    void prepareStarter(UUID player, UUID receipt, List<Change> proposed, FencedPlayerWrite lease, BooleanSupplier current) {
        prepare(player, receipt, proposed, null, lease, current, true);
    }

    private void prepare(UUID player, UUID receipt, List<Change> proposed, CatalogVersion catalog,
                         FencedPlayerWrite lease, BooleanSupplier current, boolean starter) {
        Objects.requireNonNull(receipt);
        var changes = List.copyOf(proposed);
        validateChanges(changes);
        ledger.transaction(connection -> {
            fence(connection, player, lease, current);
            if (!starter) checkCatalog(connection, catalog);
            requireIdle(connection, player);
            var escrow = escrow(connection, player);
            var originals = originals(connection, player, changes, starter);
            int before = 0, after = 0;
            for (var change : changes) {
                var original = change.original();
                if (!original.payload().equals(originals.get(original.id())))
                    throw reject(Reason.STATE, "Kit escrow changed after inventory review");
                before += original.payload().bytes().length;
                if (change.remainder() != null) after += change.remainder().bytes().length;
            }
            if (escrow.bytes() - before + after > KitLedger.MAX_PLAYER_BYTES)
                throw reject(Reason.CAPACITY, "Kit escrow remainder exceeds its byte budget");
            requireCurrent(current);
            insertReceipt(connection, player, receipt, lease, changes.size());
            try (var insert = connection.prepareStatement("""
                    INSERT INTO edx_region_kit_delivery_change(delivery_id,item_id,remainder) VALUES(?,?,?)
                    """)) {
                insert.setObject(1, receipt);
                for (var change : changes) {
                    insert.setLong(2, change.original().id());
                    insert.setBytes(3, change.remainder() == null ? null : change.remainder().bytes());
                    insert.addBatch();
                }
                insert.executeBatch();
            }
            requireCurrent(current);
            return null;
        });
    }

    /** Only when the native change demonstrably never started. The birth lease may already be retired. */
    void cancelUnstarted(UUID player, UUID receipt, FencedPlayerWrite birth) {
        requireLocal(birth);
        ledger.transaction(connection -> {
            var record = receipt(connection, receipt);
            requireOrigin(record, player, birth);
            if (record.origin().token() != birth.fencingToken()) throw reject(Reason.STATE, "Kit birth lease differs");
            if (record.state().equals("CANCELLED")) return null;
            requirePending(record);
            clearChanges(connection, receipt, record.items());
            transition(connection, receipt, "CANCELLED");
            return null;
        });
    }

    /** Caller has already proved the saved native receipt on this worker. Recovery never reapplies items. */
    void confirm(UUID player, UUID receipt, FencedPlayerWrite lease, BooleanSupplier current) {
        ledger.transaction(connection -> {
            fence(connection, player, lease, current);
            var record = receipt(connection, receipt);
            requireOrigin(record, player, lease);
            requireKind(record, NativeKind.DELIVERY);
            if (record.state().equals("COMPLETE")) {
                requireCurrent(current);
                return null;
            }
            requirePending(record);
            var changes = new ArrayList<AppliedChange>();
            try (var query = connection.prepareStatement("""
                    SELECT item_id,remainder FROM edx_region_kit_delivery_change WHERE delivery_id=? ORDER BY item_id
                    """)) {
                query.setObject(1, receipt);
                try (var rows = query.executeQuery()) {
                    while (rows.next()) changes.add(new AppliedChange(rows.getLong(1), rows.getBytes(2)));
                }
            }
            if (changes.size() != record.items()) throw reject(Reason.STATE, "Kit delivery review is incomplete");
            requireCurrent(current);
            clearChanges(connection, receipt, record.items());
            applyChanges(connection, player, changes);
            transition(connection, receipt, "COMPLETE");
            requireCurrent(current);
            return null;
        });
    }

    /**
     * Console-reviewed abandonment quarantines every reserved original stack and its planned remainder.
     * It releases the travel hold without retrying the ambiguous native delivery.
     */
    boolean abandonReviewed(Pending expected, String reason, BooleanSupplier stillOffline) {
        Objects.requireNonNull(expected);
        Objects.requireNonNull(stillOffline);
        if (!worker.equals(expected.worker()) || reason == null || reason.length() < 8 || reason.length() > 240
                || reason.isBlank() || reason.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid regional kit abandonment review");
        if (!stillOffline.getAsBoolean()) return false;
        return ledger.transaction(connection -> {
            var record = receipt(connection, expected.operation());
            if (!record.state().equals("PENDING") || !record.origin().equals(expected) || !stillOffline.getAsBoolean())
                return false;
            var id = expected.operation();
            if (expected.kind() == NativeKind.EXPERIENCE) experience(connection, id);
            try (var audit = connection.prepareStatement("""
                    INSERT INTO edx_region_kit_delivery_abandonment(delivery_id,actor,reason,quarantined_stacks)
                    VALUES(?,'00000000-0000-0000-0000-000000000000',?,?)
                    """)) {
                audit.setObject(1, id);
                audit.setString(2, reason);
                audit.setInt(3, record.items());
                audit.executeUpdate();
            }
            try (var quarantine = connection.prepareStatement("""
                    INSERT INTO edx_region_kit_delivery_quarantine(delivery_id,item_id,grant_id,slot,original,planned_remainder)
                    SELECT d.delivery_id,i.id,i.grant_id,i.slot,i.payload,d.remainder
                    FROM edx_region_kit_delivery_change AS d
                    JOIN edx_region_kit_item AS i ON i.id=d.item_id
                    WHERE d.delivery_id=? AND i.player_id=?
                    """)) {
                quarantine.setObject(1, id);
                quarantine.setObject(2, expected.player());
                if (quarantine.executeUpdate() != record.items())
                    throw reject(Reason.STATE, "Kit escrow changed before quarantine");
            }
            clearChanges(connection, id, record.items());
            try (var delete = connection.prepareStatement("""
                    DELETE FROM edx_region_kit_item AS i USING edx_region_kit_delivery_quarantine AS q
                    WHERE q.delivery_id=? AND i.player_id=? AND i.id=q.item_id
                    """)) {
                delete.setObject(1, id);
                delete.setObject(2, expected.player());
                if (delete.executeUpdate() != record.items())
                    throw reject(Reason.STATE, "Kit escrow changed during quarantine");
            }
            transition(connection, id, "ABANDONED");
            if (!stillOffline.getAsBoolean()) throw reject(Reason.STATE, "Player session changed during kit review");
            return true;
        });
    }

    Optional<Abandonment> abandonment(UUID delivery) {
        return ledger.transaction(connection -> {
            try (var query = connection.prepareStatement("""
                    SELECT d.player_id,d.origin_worker,a.reason,a.quarantined_stacks,COALESCE(x.levels,0)
                    FROM edx_region_kit_delivery_abandonment AS a
                    JOIN edx_region_kit_delivery AS d ON d.id=a.delivery_id
                    LEFT JOIN edx_region_kit_experience AS x ON x.receipt_id=d.id
                    WHERE a.delivery_id=?
                    """)) {
                query.setObject(1, delivery);
                try (var rows = query.executeQuery()) {
                    return rows.next() ? Optional.of(new Abandonment(delivery, rows.getObject(1, UUID.class),
                            rows.getString(2), rows.getString(3), rows.getInt(4), rows.getInt(5))) : Optional.empty();
                }
            }
        });
    }

    boolean blocksTransfer(UUID player) { return pending(player).isPresent(); }

    Optional<Pending> pending(UUID player) {
        return ledger.transaction(connection -> pending(connection, player));
    }

    static Optional<Pending> pending(Connection connection, UUID player) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT id,origin_worker,origin_session,origin_token,item_count
                FROM edx_region_kit_delivery WHERE player_id=? AND state='PENDING'
                """)) {
            query.setObject(1, player);
            try (var rows = query.executeQuery()) {
                return rows.next() ? Optional.of(new Pending(rows.getObject(1, UUID.class), player, rows.getString(2),
                        rows.getObject(3, UUID.class), rows.getLong(4), nativeKind(rows.getInt(5)))) : Optional.empty();
            }
        }
    }

    private static void applyChanges(Connection connection, UUID player, List<AppliedChange> changes) throws SQLException {
        try (var delete = connection.prepareStatement("DELETE FROM edx_region_kit_item WHERE player_id=? AND id=?");
             var update = connection.prepareStatement("UPDATE edx_region_kit_item SET payload=? WHERE player_id=? AND id=?")) {
            delete.setObject(1, player);
            update.setObject(2, player);
            int deletes = 0, updates = 0;
            for (var change : changes) {
                if (change.remainder() == null) {
                    delete.setLong(2, change.id());
                    delete.addBatch();
                    deletes++;
                } else {
                    update.setBytes(1, change.remainder());
                    update.setLong(3, change.id());
                    update.addBatch();
                    updates++;
                }
            }
            verifyBatch(delete, deletes);
            verifyBatch(update, updates);
        }
    }

    private static void verifyBatch(java.sql.PreparedStatement batch, int expected) throws SQLException {
        if (expected == 0) return;
        int[] counts = batch.executeBatch();
        if (counts.length != expected) throw reject(Reason.STATE, "Kit escrow changed before delivery confirmation");
        for (int count : counts) {
            if (count != 1 && count != Statement.SUCCESS_NO_INFO)
                throw reject(Reason.STATE, "Kit escrow changed before delivery confirmation");
        }
    }

    private static HashMap<Long, Payload> originals(Connection connection, UUID player, List<Change> changes, boolean starter) throws SQLException {
        var originals = new HashMap<Long, Payload>();
        var ids = connection.createArrayOf("int8", changes.stream().map(change -> change.original().id()).toArray(Long[]::new));
        try (var query = connection.prepareStatement("""
                SELECT id,slot,payload FROM edx_region_kit_item WHERE player_id=? AND id=ANY(?) AND (grant_id=?)=?
                """)) {
            query.setObject(1, player);
            query.setArray(2, ids);
            query.setObject(3, starterOperation(player));
            query.setBoolean(4, starter);
            try (var rows = query.executeQuery()) {
                while (rows.next()) originals.put(rows.getLong(1), new Payload(rows.getInt(2), rows.getBytes(3)));
            }
        } finally {
            ids.free();
        }
        return originals;
    }

    private static void clearChanges(Connection connection, UUID receipt, int expected) throws SQLException {
        try (var delete = connection.prepareStatement("DELETE FROM edx_region_kit_delivery_change WHERE delivery_id=?")) {
            delete.setObject(1, receipt);
            if (delete.executeUpdate() != expected) throw reject(Reason.STATE, "Kit delivery review changed");
        }
    }

    private static void transition(Connection connection, UUID receipt, String next) throws SQLException {
        try (var update = connection.prepareStatement("UPDATE edx_region_kit_delivery SET state=? WHERE id=? AND state='PENDING'")) {
            update.setString(1, next);
            update.setObject(2, receipt);
            if (update.executeUpdate() != 1) throw reject(Reason.STATE, "Kit receipt changed");
        }
    }

    private static Receipt receipt(Connection connection, UUID receipt) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT player_id,origin_worker,origin_session,origin_token,state,item_count
                FROM edx_region_kit_delivery WHERE id=? FOR UPDATE
                """)) {
            query.setObject(1, receipt);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) throw reject(Reason.STATE, "Kit receipt is unknown");
                int items = rows.getInt(6);
                return new Receipt(new Pending(receipt, rows.getObject(1, UUID.class), rows.getString(2),
                        rows.getObject(3, UUID.class), rows.getLong(4), nativeKind(items)), rows.getString(5), items);
            }
        }
    }

    private static NativeKind nativeKind(int items) {
        return items == 0 ? NativeKind.EXPERIENCE : NativeKind.DELIVERY;
    }

    private static void requireKind(Receipt receipt, NativeKind kind) {
        if (receipt.origin().kind() != kind) throw reject(Reason.STATE, "Kit receipt belongs to a different native action");
    }

    private static void insertReceipt(Connection connection, UUID player, UUID receipt, FencedPlayerWrite lease, int items)
            throws SQLException {
        try (var begin = connection.prepareStatement("""
                INSERT INTO edx_region_kit_delivery(id,player_id,origin_worker,origin_session,origin_token,item_count,state)
                VALUES(?,?,?,?,?,?,'PENDING') ON CONFLICT(id) DO NOTHING
                """)) {
            begin.setObject(1, receipt);
            begin.setObject(2, player);
            begin.setString(3, lease.serverId());
            begin.setObject(4, lease.sessionId());
            begin.setLong(5, lease.fencingToken());
            begin.setInt(6, items);
            if (begin.executeUpdate() != 1) throw reject(Reason.STATE, "Kit receipt was already used");
        }
    }

    private static Experience experience(Connection connection, UUID receipt) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT kit,reviewed_tier,levels FROM edx_region_kit_experience WHERE receipt_id=?
                """)) {
            query.setObject(1, receipt);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) throw reject(Reason.STATE, "Kit XP review is missing");
                return new Experience(rows.getString(1), rows.getInt(2), rows.getInt(3));
            }
        }
    }

    private static void requirePending(Receipt receipt) {
        if (!receipt.state().equals("PENDING")) throw reject(Reason.STATE, "Kit receipt is already settled");
    }

    private void requireOrigin(Receipt receipt, UUID player, FencedPlayerWrite lease) {
        var origin = receipt.origin();
        if (!origin.player().equals(player) || !origin.worker().equals(worker) || lease.fencingToken() < origin.token()
                || lease.fencingToken() == origin.token() && !lease.sessionId().equals(origin.session()))
            throw reject(Reason.STATE, "Kit receipt belongs to a different owner, worker, or session");
    }

    private static boolean recordOperation(Connection connection, UUID id, UUID player, String kit, String kind,
                                           int tier, String fingerprint, BigDecimal price, FencedPlayerWrite lease) throws SQLException {
        try (var insert = connection.prepareStatement("""
                INSERT INTO edx_region_kit_operation(id,player_id,kit,kind,tier,fingerprint,price,origin_worker,origin_session,origin_token)
                VALUES(?,?,?,?,?,?,?,?,?,?) ON CONFLICT(id) DO NOTHING
                """)) {
            insert.setObject(1, id);
            insert.setObject(2, player);
            insert.setString(3, kit);
            insert.setString(4, kind);
            insert.setInt(5, tier);
            insert.setString(6, fingerprint);
            insert.setBigDecimal(7, price);
            insert.setString(8, lease.serverId());
            insert.setObject(9, lease.sessionId());
            insert.setLong(10, lease.fencingToken());
            if (insert.executeUpdate() == 1) return true;
        }
        try (var query = connection.prepareStatement("""
                SELECT player_id,kit,kind,fingerprint FROM edx_region_kit_operation WHERE id=?
                """)) {
            query.setObject(1, id);
            try (var rows = query.executeQuery()) {
                if (!rows.next() || !player.equals(rows.getObject(1, UUID.class)) || !kit.equals(rows.getString(2))
                        || !kind.equals(rows.getString(3)) || !fingerprint.equals(rows.getString(4)))
                    throw reject(Reason.STATE, "Kit operation reference belongs to another request");
                return false;
            }
        }
    }

    private static KitState state(Connection connection, UUID player, String kit) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT tier,cooldown_until,claims FROM edx_region_kit_state WHERE player_id=? AND kit=?
                """)) {
            query.setObject(1, player);
            query.setString(2, kit);
            try (var rows = query.executeQuery()) {
                return rows.next() ? new KitState(rows.getInt(1), rows.getLong(2), rows.getLong(3)) : new KitState(1, 0, 0);
            }
        }
    }

    private static void writeState(Connection connection, UUID player, String kit, KitState state) throws SQLException {
        try (var write = connection.prepareStatement("""
                INSERT INTO edx_region_kit_state(player_id,kit,tier,cooldown_until,claims) VALUES(?,?,?,?,?)
                ON CONFLICT(player_id,kit) DO UPDATE
                SET tier=EXCLUDED.tier,cooldown_until=EXCLUDED.cooldown_until,claims=EXCLUDED.claims
                """)) {
            write.setObject(1, player);
            write.setString(2, kit);
            write.setInt(3, state.tier());
            write.setLong(4, state.cooldownUntil());
            write.setLong(5, state.claims());
            write.executeUpdate();
        }
    }

    private static long databaseMillis(Connection connection) throws SQLException {
        try (var sql = connection.createStatement();
             var rows = sql.executeQuery("SELECT floor(extract(epoch FROM clock_timestamp())*1000)::bigint")) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private static Escrow escrow(Connection connection, UUID player) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT COUNT(*),COALESCE(SUM(octet_length(payload)),0)
                FROM edx_region_kit_item WHERE player_id=?
                """)) {
            query.setObject(1, player);
            try (var rows = query.executeQuery()) {
                rows.next();
                return new Escrow(rows.getInt(1), rows.getInt(2));
            }
        }
    }

    private static void checkCatalog(Connection connection, CatalogVersion catalog) throws SQLException {
        try (var query = connection.prepareStatement("SELECT epoch,digest FROM edx_region_kit_catalog WHERE singleton=1 FOR SHARE");
             var rows = query.executeQuery()) {
            if (!rows.next() || rows.getLong(1) != catalog.epoch() || !catalog.digest().equals(rows.getString(2)))
                throw reject(Reason.CATALOG, "Regional kit catalog epoch or content differs from the network");
        }
    }

    private static void charge(Connection connection, UUID id, BigDecimal price, Charge charge) throws SQLException {
        if (price.signum() > 0 && (charge == null || !charge.debit(connection, id, price)))
            throw reject(Reason.FUNDS, "Kit price could not be paid");
    }

    private static void requireIdle(Connection connection, UUID player) throws SQLException {
        if (pending(connection, player).isPresent()) throw reject(Reason.BUSY, "A kit delivery or XP upgrade still needs review");
    }

    private void fence(Connection connection, UUID player, FencedPlayerWrite lease, BooleanSupplier current) throws SQLException {
        requireLocal(lease);
        requireCurrent(current);
        RegionalLedger.fence(connection, player, lease);
        requireCurrent(current);
    }

    private void requireLocal(FencedPlayerWrite lease) {
        if (lease == null || !worker.equals(lease.serverId()))
            throw reject(Reason.STATE, "Kit operation requires authority on this worker");
    }

    private static void requireCurrent(BooleanSupplier current) {
        if (!current.getAsBoolean()) throw reject(Reason.STATE, "Kit worker session changed");
    }

    private static Rejected reject(Reason reason, String message) { return new Rejected(reason, message); }

    private static void requireKit(String kit) {
        if (kit == null || !kit.matches("[a-z0-9][a-z0-9_-]{0,31}")) throw new IllegalArgumentException("Invalid kit identifier");
    }

    private static void requirePrice(BigDecimal price) {
        if (price == null || price.signum() < 0 || price.scale() < -8 || price.scale() > 8 || price.compareTo(MAX_PRICE) > 0)
            throw new IllegalArgumentException("Invalid kit price");
    }

    private static int bytes(List<Payload> items) {
        return items.stream().mapToInt(item -> item.bytes().length).sum();
    }

    private static void validateChanges(List<Change> changes) {
        if (changes.isEmpty() || changes.size() > MAX_BATCH) throw new IllegalArgumentException("Invalid kit delivery batch");
        var ids = new HashSet<Long>();
        int before = 0, after = 0;
        for (var change : changes) {
            if (!ids.add(change.original().id())) throw new IllegalArgumentException("Duplicate kit escrow item");
            before += change.original().payload().bytes().length;
            if (change.remainder() != null) after += change.remainder().bytes().length;
        }
        if (before > KitLedger.MAX_GRANT_BYTES || after > KitLedger.MAX_GRANT_BYTES)
            throw new IllegalArgumentException("Kit delivery exceeds its byte budget");
    }

    private static String fingerprint(Grant grant) {
        return fingerprint(grant.catalog(), grant.price(), grant.tier(), grant.cooldownMillis(), grant.claimLimit(),
                grant.capacity(), grant.items());
    }

    private static String fingerprint(CatalogVersion catalog, BigDecimal price, int tier, long cooldown,
                                      int claimLimit, int capacity, List<Payload> items) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var data = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
                data.writeLong(catalog == null ? 0 : catalog.epoch());
                data.writeUTF(catalog == null ? STARTER_ID : catalog.digest());
                data.writeUTF(price.stripTrailingZeros().toPlainString());
                data.writeInt(tier);
                data.writeLong(cooldown);
                data.writeInt(claimLimit);
                data.writeInt(capacity);
                data.writeInt(items.size());
                for (var item : items) {
                    byte[] payload = item.bytes();
                    data.writeInt(item.slot());
                    data.writeInt(payload.length);
                    data.write(payload);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("Could not fingerprint regional kit operation", impossible);
        }
    }
}
