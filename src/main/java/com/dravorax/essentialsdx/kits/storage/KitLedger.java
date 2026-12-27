package com.dravorax.essentialsdx.kits.storage;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Durable, bounded kit reservations and overflow. No Bukkit objects enter this class.
 * Call from a storage worker, never a server region thread. All public operations are serialized.
 * Minecraft inventories and economy providers are separate resources: uncertain reservations are
 * retained for human review after restart, not automatically replayed or refunded.
 */
public final class KitLedger implements AutoCloseable {
    public static final int MAX_ITEM_BYTES = 256 * 1024;
    public static final int MAX_GRANT_BYTES = 4 * 1024 * 1024;
    public static final int MAX_PLAYER_BYTES = 16 * 1024 * 1024;
    public static final int MAX_QUEUE_ITEMS = 2000;
    public static final int MAX_KIT_ITEMS = 41;
    public static final int MAX_NATIVE_RECEIPTS_PER_CHECK = 64;
    private final Connection connection;
    private final FileChannel lockChannel;
    private final FileLock fileLock;
    private boolean closed;
    private boolean broken;

    /** Slots 0..35 are storage; 36 boots, 37 leggings, 38 chestplate, 39 helmet, 40 offhand. */
    public record Payload(int slot, byte[] bytes) {
        public Payload {
            if (slot < 0 || slot > 40) throw new IllegalArgumentException("Kit item slot must be 0..40");
            Objects.requireNonNull(bytes, "bytes");
            if (bytes.length == 0 || bytes.length > MAX_ITEM_BYTES)
                throw new IllegalArgumentException("Kit item payload must be 1.." + MAX_ITEM_BYTES + " bytes");
            bytes = bytes.clone();
        }
        @Override public byte[] bytes() { return bytes.clone(); }
        @Override public boolean equals(Object other) {
            return other instanceof Payload payload && slot == payload.slot && Arrays.equals(bytes, payload.bytes);
        }
        @Override public int hashCode() { return 31 * Integer.hashCode(slot) + Arrays.hashCode(bytes); }
    }
    public record Delivery(String id, List<Payload> items) {
        public Delivery { items = List.copyOf(items); }
    }
    public record PlayerSnapshot(Map<String, Long> cooldowns, Map<String, Integer> tiers,
                                 int queuedItems, int reviewItems) {
        public PlayerSnapshot { cooldowns = Map.copyOf(cooldowns); tiers = Map.copyOf(tiers); }
    }
    public enum Reason { COOLDOWN, CAPACITY, BUSY, STATE, TIER, CLAIM_LIMIT }
    public static final class RejectedException extends IllegalStateException {
        private static final long serialVersionUID = 1L;
        private final Reason reason;
        public RejectedException(Reason reason, String message) { super(message); this.reason = reason; }
        public Reason reason() { return reason; }
    }
    public enum Kind { GRANT, DELIVERY, UPGRADE }
    public record NativeReceipt(UUID id, Kind kind) {
        public NativeReceipt {
            Objects.requireNonNull(id);
            if (kind != Kind.DELIVERY && kind != Kind.UPGRADE)
                throw new IllegalArgumentException("Invalid native kit receipt kind");
        }
    }
    public record CommandReward(String mode, String command) {
        public CommandReward {
            if (!java.util.Set.of("CONSOLE", "PLAYER").contains(mode) || command == null || command.isBlank()
                    || command.length() > 1000 || command.startsWith("/") || command.chars().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException("Invalid trusted kit command reward");
        }
    }
    public record PendingCommand(String id, String operation, UUID player, String kit, String mode, String command, String status) { }
    public record Review(String id, UUID player, String kit, Kind kind, long createdMillis,
                         String reason, int itemCount) { }

    /** Opens an exclusively owned local SQLite file and quarantines incomplete previous operations. */
    public KitLedger(Path database) throws SQLException {
        Objects.requireNonNull(database, "database");
        Connection opened = null;
        FileChannel channel = null;
        FileLock acquired = null;
        try {
            Path absolute = database.toAbsolutePath().normalize();
            Files.createDirectories(absolute.getParent());
            channel = FileChannel.open(absolute.resolveSibling(absolute.getFileName() + ".lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            acquired = channel.tryLock();
            if (acquired == null) throw new IOException("Kit ledger is already open by another process");
            opened = DriverManager.getConnection("jdbc:sqlite:" + absolute);
            try (var statement = opened.createStatement()) {
                statement.execute("PRAGMA busy_timeout=10000");
                statement.execute("PRAGMA journal_mode=WAL");
                statement.execute("PRAGMA synchronous=FULL");
                statement.execute("PRAGMA foreign_keys=ON");
                statement.execute("CREATE TABLE IF NOT EXISTS kit_metadata (key TEXT PRIMARY KEY, value TEXT NOT NULL)");
                statement.execute("INSERT OR IGNORE INTO kit_metadata(key,value) VALUES('schema_version','1')");
                try (var version = statement.executeQuery("SELECT value FROM kit_metadata WHERE key='schema_version'")) {
                    if (!version.next() || !version.getString(1).equals("1"))
                        throw new SQLException("Unsupported kit ledger schema version; restore the matching plugin version");
                }
                statement.execute("CREATE TABLE IF NOT EXISTS kit_state (player TEXT NOT NULL, kit TEXT NOT NULL,"
                        + " cooldown INTEGER NOT NULL DEFAULT 0, tier INTEGER NOT NULL DEFAULT 1, PRIMARY KEY(player,kit))");
                statement.execute("CREATE TABLE IF NOT EXISTS kit_claim_counts (player TEXT NOT NULL, kit TEXT NOT NULL,"
                        + " count INTEGER NOT NULL CHECK(count > 0), PRIMARY KEY(player,kit))");
                statement.execute("CREATE TABLE IF NOT EXISTS kit_operations (id TEXT PRIMARY KEY, player TEXT NOT NULL,"
                        + " kit TEXT NOT NULL, kind TEXT NOT NULL, status TEXT NOT NULL, created INTEGER NOT NULL,"
                        + " old_cooldown INTEGER NOT NULL DEFAULT 0, new_cooldown INTEGER NOT NULL DEFAULT 0,"
                        + " old_tier INTEGER NOT NULL DEFAULT 1, new_tier INTEGER NOT NULL DEFAULT 1,"
                        + " note TEXT NOT NULL DEFAULT '', resolved_by TEXT NOT NULL DEFAULT '')");
                statement.execute("CREATE INDEX IF NOT EXISTS kit_operations_owner ON kit_operations(player,kit,status)");
                statement.execute("CREATE TABLE IF NOT EXISTS kit_items (id INTEGER PRIMARY KEY AUTOINCREMENT,"
                        + " player TEXT NOT NULL, slot INTEGER NOT NULL CHECK(slot BETWEEN 0 AND 40),"
                        + " payload BLOB NOT NULL, status TEXT NOT NULL, operation TEXT NOT NULL,"
                        + " FOREIGN KEY(operation) REFERENCES kit_operations(id))");
                statement.execute("CREATE INDEX IF NOT EXISTS kit_items_owner ON kit_items(player,status,id)");
                statement.execute("CREATE INDEX IF NOT EXISTS kit_items_operation ON kit_items(operation)");
                statement.execute("CREATE TABLE IF NOT EXISTS kit_command_rewards(id TEXT PRIMARY KEY,operation TEXT NOT NULL,player TEXT NOT NULL,kit TEXT NOT NULL,mode TEXT NOT NULL,command TEXT NOT NULL,status TEXT NOT NULL,note TEXT NOT NULL DEFAULT '',sequence_no INTEGER NOT NULL,FOREIGN KEY(operation) REFERENCES kit_operations(id))");
                statement.execute("CREATE INDEX IF NOT EXISTS kit_command_owner ON kit_command_rewards(player,status,id)");
            }
            connection = opened; lockChannel = channel; fileLock = acquired;
            transaction(() -> {
                // Older builds could discard a grant but leave its command capacity
                // reserved. Honor that existing staff decision, retaining its audit
                // context; never make an abandoned reward eligible for dispatch.
                update("UPDATE kit_command_rewards SET status='DISCARDED',note=note ||"
                        + " (SELECT ' | Parent discard by ' || o.resolved_by || ': ' || o.note FROM kit_operations o WHERE o.id=kit_command_rewards.operation)"
                        + " WHERE status IN ('HELD','REVIEW') AND EXISTS"
                        + " (SELECT 1 FROM kit_operations o WHERE o.id=kit_command_rewards.operation AND o.status='DISCARDED')");
                update("UPDATE kit_command_rewards SET status='REVIEW',note='Restart before command outcome was confirmed; never auto-replay' WHERE status IN ('HELD','IN_FLIGHT')");
                update("UPDATE kit_items SET status='REVIEW' WHERE status IN ('HELD','IN_FLIGHT')");
                update("UPDATE kit_operations SET status='REVIEW',note=note || ' | Recovery: ' || ? WHERE status IN ('PREPARED','IN_FLIGHT')",
                        "Restart before external inventory or payment outcome was confirmed; never automatically replay.");
                return null;
            });
        } catch (SQLException | IOException | OverlappingFileLockException failure) {
            if (opened != null) try { opened.close(); } catch (SQLException close) { failure.addSuppressed(close); }
            if (acquired != null) try { acquired.release(); } catch (IOException close) { failure.addSuppressed(close); }
            if (channel != null) try { channel.close(); } catch (IOException close) { failure.addSuppressed(close); }
            if (failure instanceof SQLException sql) throw sql;
            throw new SQLException("Unable to open exclusive kit ledger", failure);
        }
    }

    /** Reserves cooldown and queue capacity before the caller charges an external currency. */
    public synchronized String prepareGrant(UUID player, String kit, long nowMillis, long cooldownMillis,
                                            List<Payload> items, int maxQueue) throws SQLException {
        return prepareGrant(player, kit, nowMillis, cooldownMillis, items, maxQueue, List.of());
    }

    public synchronized String prepareGrant(UUID player, String kit, long nowMillis, long cooldownMillis,
                                            List<Payload> items, int maxQueue, List<CommandReward> commands) throws SQLException {
        return prepareGrant(player, kit, nowMillis, cooldownMillis, items, maxQueue, commands, 0);
    }

    public synchronized String prepareGrant(UUID player, String kit, long nowMillis, long cooldownMillis,
                                            List<Payload> items, int maxQueue, List<CommandReward> commands,
                                            int claimLimit) throws SQLException {
        if (claimLimit < 0 || claimLimit > 1000000) throw new IllegalArgumentException("Invalid kit claim limit");
        commands = List.copyOf(commands);
        if (commands.size() > 16) throw new IllegalArgumentException("Maximum 16 command rewards per grant");
        final List<CommandReward> capturedCommands = commands;
        player = Objects.requireNonNull(player, "player");
        validateKit(kit); validateTime(nowMillis, cooldownMillis); validateQueueLimit(maxQueue);
        List<Payload> captured = validatePayloads(items, MAX_KIT_ITEMS, MAX_GRANT_BYTES, true);
        if (captured.isEmpty()) throw new IllegalArgumentException("A kit must contain at least one item");
        final UUID owner = player;
        final long until = Math.addExact(nowMillis, cooldownMillis);
        return transaction(() -> {
            requireNoPending(owner, kit);
            if (claimLimit > 0 && scalar("SELECT COALESCE((SELECT count FROM kit_claim_counts WHERE player=? AND kit=?),0)",
                    owner.toString(), kit) >= claimLimit) throw rejected(Reason.CLAIM_LIMIT, "Kit claim limit reached");
            ensureState(owner, kit);
            long previous = stateLong(owner, kit, "cooldown", 0);
            if (previous > nowMillis) throw rejected(Reason.COOLDOWN, "Kit is on cooldown until " + previous);
            capacity(owner, captured, maxQueue);
            if (scalar("SELECT COUNT(*) FROM kit_command_rewards WHERE player=? AND status IN ('HELD','PENDING','IN_FLIGHT','REVIEW')", owner.toString())
                    + capturedCommands.size() > 64) throw rejected(Reason.CAPACITY, "Command reward backlog requires review");
            String id = UUID.randomUUID().toString();
            update("INSERT INTO kit_operations(id,player,kit,kind,status,created,old_cooldown,new_cooldown)"
                    + " VALUES(?,?,?,'GRANT','PREPARED',?,?,?)", id, owner.toString(), kit, nowMillis, previous, until);
            update("UPDATE kit_state SET cooldown=? WHERE player=? AND kit=?", until, owner.toString(), kit);
            insertItems(owner, id, "HELD", captured);
            for (int sequence = 0; sequence < capturedCommands.size(); sequence++) {
                CommandReward reward = capturedCommands.get(sequence);
                update("INSERT INTO kit_command_rewards(id,operation,player,kit,mode,command,status,sequence_no) VALUES(?,?,?,?,?,?,'HELD',?)",
                        UUID.randomUUID().toString(), id, owner.toString(), kit, reward.mode(), reward.command(), sequence);
            }
            return id;
        });
    }

    /** Idempotent commit. Only call after a confirmed successful currency charge (or for a free kit). */
    public synchronized void commitPrepared(String id) throws SQLException {
        transaction(() -> {
            Operation operation = operation(id, Kind.GRANT);
            if (operation.status.equals("COMMITTED")) return null;
            requireStatus(operation, "PREPARED");
            update("UPDATE kit_items SET status='QUEUED' WHERE operation=? AND status='HELD'", id);
            update("UPDATE kit_operations SET status='COMMITTED' WHERE id=?", id);
            update("INSERT INTO kit_claim_counts(player,kit,count) VALUES(?,?,1)"
                    + " ON CONFLICT(player,kit) DO UPDATE SET count=count+1", operation.player, operation.kit);
            update("UPDATE kit_command_rewards SET status='PENDING' WHERE operation=? AND status='HELD'", id);
            return null;
        });
    }

    /** Cancel only when the caller knows no payment happened. Restores the exact previous cooldown. */
    public synchronized void cancelPrepared(String id) throws SQLException {
        transaction(() -> {
            Operation operation = operation(id, Kind.GRANT);
            if (operation.status.equals("CANCELLED")) return null;
            requireStatus(operation, "PREPARED");
            update("DELETE FROM kit_items WHERE operation=? AND status='HELD'", id);
            update("UPDATE kit_command_rewards SET status='CANCELLED' WHERE operation=? AND status='HELD'", id);
            update("UPDATE kit_state SET cooldown=? WHERE player=? AND kit=? AND cooldown=?",
                    operation.oldCooldown, operation.player, operation.kit, operation.newCooldown);
            update("UPDATE kit_operations SET status='CANCELLED' WHERE id=?", id);
            return null;
        });
    }

    /** Durably marks a bounded batch IN_FLIGHT before any native inventory mutation. */
    public synchronized Optional<Delivery> reserveDelivery(UUID player, int maxEntries) throws SQLException {
        Objects.requireNonNull(player, "player"); validateQueueLimit(maxEntries);
        return transaction(() -> {
            if (scalar("SELECT COUNT(*) FROM kit_operations WHERE player=? AND kind='DELIVERY' AND status='IN_FLIGHT'",
                    player.toString()) != 0) throw rejected(Reason.BUSY, "A kit delivery is already in progress");
            List<Long> ids = new ArrayList<>();
            List<Payload> items = new ArrayList<>();
            try (var statement = statement("SELECT id,slot,payload FROM kit_items WHERE player=? AND status='QUEUED' ORDER BY id LIMIT ?",
                    player.toString(), maxEntries); var rows = statement.executeQuery()) {
                while (rows.next()) { ids.add(rows.getLong(1)); items.add(new Payload(rows.getInt(2), rows.getBytes(3))); }
            }
            if (items.isEmpty()) return Optional.empty();
            String id = UUID.randomUUID().toString();
            update("INSERT INTO kit_operations(id,player,kit,kind,status,created) VALUES(?,?,'','DELIVERY','IN_FLIGHT',?)",
                    id, player.toString(), System.currentTimeMillis());
            try (var statement = connection.prepareStatement("UPDATE kit_items SET status='IN_FLIGHT',operation=? WHERE id=? AND status='QUEUED'")) {
                for (long itemId : ids) { statement.setString(1, id); statement.setLong(2, itemId); statement.addBatch(); }
                statement.executeBatch();
            }
            return Optional.of(new Delivery(id, items));
        });
    }

    /**
     * Completes a checkpointed inventory delivery and requeues exact remaining stacks. The caller
     * must verify the persisted native receipt before this acknowledgement. A write whose
     * checkpoint cannot be confirmed must instead be marked for review.
     */
    public synchronized void finishDelivery(String id, List<Payload> leftovers) throws SQLException {
        List<Payload> captured = validatePayloads(leftovers, MAX_QUEUE_ITEMS, MAX_PLAYER_BYTES, false);
        transaction(() -> {
            Operation operation = operation(id, Kind.DELIVERY);
            // Do not replay an old completion carrying different leftovers.
            if (operation.status.equals("COMPLETE")) return null;
            requireStatus(operation, "IN_FLIGHT");
            long count = scalar("SELECT COUNT(*) FROM kit_items WHERE operation=? AND status='IN_FLIGHT'", id);
            if (captured.size() > count)
                throw rejected(Reason.CAPACITY, "Delivery leftovers exceed the reserved item count");
            update("DELETE FROM kit_items WHERE operation=? AND status='IN_FLIGHT'", id);
            // Changing a stack amount can slightly increase the length of compressed native NBT.
            // Compare against the overall byte budget, not the pre-delivery compressed length.
            capacity(UUID.fromString(operation.player), captured, MAX_QUEUE_ITEMS);
            insertItems(UUID.fromString(operation.player), id, "QUEUED", captured);
            update("UPDATE kit_operations SET status='COMPLETE' WHERE id=?", id);
            return null;
        });
    }

    /** Safe when no native inventory mutation started; otherwise use markReview instead. */
    public synchronized void cancelDelivery(String id) throws SQLException {
        transaction(() -> {
            Operation operation = operation(id, Kind.DELIVERY);
            if (operation.status.equals("CANCELLED")) return null;
            requireStatus(operation, "IN_FLIGHT");
            update("UPDATE kit_items SET status='QUEUED' WHERE operation=? AND status='IN_FLIGHT'", id);
            update("UPDATE kit_operations SET status='CANCELLED' WHERE id=?", id);
            return null;
        });
    }

    /** Quarantines an ambiguous operation without changing balances, cooldowns, or native items. */
    public synchronized void markReview(String id, String reason) throws SQLException {
        validateText(reason, "reason", 1000);
        transaction(() -> {
            Operation operation = operation(id, null);
            if (operation.status.equals("REVIEW")) return null;
            if (!operation.status.equals("PREPARED") && !operation.status.equals("IN_FLIGHT"))
                throw rejected(Reason.STATE, "Only incomplete operations can be marked for review");
            update("UPDATE kit_items SET status='REVIEW' WHERE operation=? AND status IN ('HELD','IN_FLIGHT')", id);
            update("UPDATE kit_command_rewards SET status='REVIEW',note=note || ' | Grant review: ' || ?"
                    + " WHERE operation=? AND status='HELD'", reason, id);
            update("UPDATE kit_operations SET status='REVIEW',note=note || ' | Review: ' || ? WHERE id=?", reason, id);
            return null;
        });
    }

    /** Persists the external currency, amount and provider before the caller attempts a debit. */
    public synchronized void annotate(String id, String details) throws SQLException {
        validateText(details, "details", 2000);
        transaction(() -> {
            Operation operation = operation(id, null);
            if (!operation.status.equals("PREPARED") && !operation.status.equals("IN_FLIGHT"))
                throw rejected(Reason.STATE, "Only incomplete operations can be annotated");
            update("UPDATE kit_operations SET note=? WHERE id=?", details, id);
            return null;
        });
    }

    /** Reserves a compare-and-set tier upgrade before the caller charges the player. */
    public synchronized String prepareUpgrade(UUID player, String kit, int expectedTier, int newTier,
                                              long nowMillis) throws SQLException {
        Objects.requireNonNull(player, "player"); validateKit(kit); validateTime(nowMillis, 0);
        if (expectedTier < 1 || newTier != expectedTier + 1 || newTier > 1000)
            throw new IllegalArgumentException("An upgrade must advance exactly one tier, up to 1000");
        return transaction(() -> {
            requireNoPending(player, kit); ensureState(player, kit);
            if (stateLong(player, kit, "tier", 1) != expectedTier)
                throw rejected(Reason.TIER, "Kit tier changed before the upgrade was reserved");
            String id = UUID.randomUUID().toString();
            update("INSERT INTO kit_operations(id,player,kit,kind,status,created,old_tier,new_tier)"
                    + " VALUES(?,?,?,'UPGRADE','PREPARED',?,?,?)", id, player.toString(), kit, nowMillis, expectedTier, newTier);
            return id;
        });
    }

    public synchronized void commitUpgrade(String id) throws SQLException {
        transaction(() -> {
            Operation operation = operation(id, Kind.UPGRADE);
            if (operation.status.equals("COMMITTED")) return null;
            requireStatus(operation, "PREPARED");
            if (update("UPDATE kit_state SET tier=? WHERE player=? AND kit=? AND tier=?",
                    operation.newTier, operation.player, operation.kit, operation.oldTier) != 1)
                throw rejected(Reason.TIER, "Kit tier changed before upgrade commit");
            update("UPDATE kit_operations SET status='COMMITTED' WHERE id=?", id);
            return null;
        });
    }

    public synchronized void cancelUpgrade(String id) throws SQLException {
        transaction(() -> {
            Operation operation = operation(id, Kind.UPGRADE);
            if (operation.status.equals("CANCELLED")) return null;
            requireStatus(operation, "PREPARED");
            update("UPDATE kit_operations SET status='CANCELLED' WHERE id=?", id);
            return null;
        });
    }

    public synchronized long cooldownUntil(UUID player, String kit) throws SQLException {
        Objects.requireNonNull(player, "player"); validateKit(kit); ensureOpen();
        return stateLong(player, kit, "cooldown", 0);
    }
    public synchronized int tier(UUID player, String kit) throws SQLException {
        Objects.requireNonNull(player, "player"); validateKit(kit); ensureOpen();
        return (int) stateLong(player, kit, "tier", 1);
    }
    public synchronized int queuedCount(UUID player) throws SQLException {
        Objects.requireNonNull(player, "player"); ensureOpen();
        return (int) scalar("SELECT COUNT(*) FROM kit_items WHERE player=? AND status='QUEUED'", player.toString());
    }
    public synchronized PlayerSnapshot snapshot(UUID player) throws SQLException {
        Objects.requireNonNull(player, "player");
        return transaction(() -> {
            Map<String, Long> cooldowns = new LinkedHashMap<>();
            Map<String, Integer> tiers = new LinkedHashMap<>();
            try (var statement = statement("SELECT kit,cooldown,tier FROM kit_state WHERE player=? ORDER BY kit", player.toString());
                 var rows = statement.executeQuery()) {
                while (rows.next()) { cooldowns.put(rows.getString(1), rows.getLong(2)); tiers.put(rows.getString(1), rows.getInt(3)); }
            }
            int queued = 0, review = 0;
            try (var statement = statement("SELECT status,COUNT(*) FROM kit_items WHERE player=? GROUP BY status", player.toString());
                 var rows = statement.executeQuery()) {
                while (rows.next()) {
                    if (rows.getString(1).equals("QUEUED")) queued = rows.getInt(2);
                    if (rows.getString(1).equals("REVIEW")) review = rows.getInt(2);
                }
            }
            return new PlayerSnapshot(cooldowns, tiers, queued, review);
        });
    }

    public synchronized List<Review> reviews(UUID player, int limit) throws SQLException {
        Objects.requireNonNull(player, "player"); ensureOpen();
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Review page size must be 1..100");
        List<Review> result = new ArrayList<>();
        try (var statement = statement("SELECT o.id,o.kit,o.kind,o.created,o.note,"
                + "(SELECT COUNT(*) FROM kit_items i WHERE i.operation=o.id) FROM kit_operations o"
                + " WHERE o.player=? AND o.status='REVIEW' ORDER BY o.created,o.id LIMIT ?", player.toString(), limit);
             var rows = statement.executeQuery()) {
            while (rows.next()) result.add(new Review(rows.getString(1), player, rows.getString(2),
                    Kind.valueOf(rows.getString(3)), rows.getLong(4), rows.getString(5), rows.getInt(6)));
        }
        return List.copyOf(result);
    }

    public synchronized List<Payload> reviewItems(String id) throws SQLException {
        ensureOpen(); requireStatus(operation(id, null), "REVIEW");
        List<Payload> result = new ArrayList<>();
        try (var statement = statement("SELECT slot,payload FROM kit_items WHERE operation=? AND status='REVIEW' ORDER BY id", id);
             var rows = statement.executeQuery()) {
            while (rows.next()) result.add(new Payload(rows.getInt(1), rows.getBytes(2)));
        }
        return List.copyOf(result);
    }

    /** Audited acknowledgement only. Never refunds money or repeats possibly delivered items. */
    public synchronized void discardReview(String id, String actor, String reason) throws SQLException {
        validateText(actor, "actor", 128); validateText(reason, "reason", 1000);
        transaction(() -> {
            if (scalar("SELECT COUNT(*) FROM kit_command_rewards WHERE id=? AND status='REVIEW'", id) == 1) {
                update("UPDATE kit_command_rewards SET status='DISCARDED',note=note || ? WHERE id=? AND status='REVIEW'",
                        " | Discard acknowledgement by " + actor + ": " + reason, id);
                return null;
            }
            Operation operation = operation(id, null);
            requireStatus(operation, "REVIEW");
            update("DELETE FROM kit_items WHERE operation=? AND status='REVIEW'", id);
            update("UPDATE kit_command_rewards SET status='DISCARDED',note=note || ?"
                    + " WHERE operation=? AND status IN ('HELD','REVIEW')",
                    " | Parent discard acknowledgement by " + actor + ": " + reason, id);
            update("UPDATE kit_operations SET status='DISCARDED',resolved_by=?,note=? WHERE id=?",
                    actor, operation.note + " | Resolution: " + reason, id);
            return null;
        });
    }

    /** Cleanup evidence comes only from terminal operations still known to this player's ledger. */
    public synchronized Set<NativeReceipt> terminalNativeReceipts(UUID player, List<NativeReceipt> receipts) throws SQLException {
        Objects.requireNonNull(player);
        if (receipts.size() > MAX_NATIVE_RECEIPTS_PER_CHECK)
            throw new IllegalArgumentException("Too many native kit receipts");
        if (receipts.isEmpty()) return Set.of();
        ensureOpen();
        var bindings = new ArrayList<Object>(receipts.size() * 2 + 1);
        for (var receipt : receipts) {
            bindings.add(receipt.id().toString());
            bindings.add(receipt.kind().name());
        }
        bindings.add(player.toString());
        String values = String.join(",", java.util.Collections.nCopies(receipts.size(), "(?,?)"));
        String query = "WITH candidates(id,kind) AS (VALUES " + values + ")"
                + " SELECT o.id,o.kind FROM candidates c JOIN kit_operations o ON o.id=c.id AND o.kind=c.kind"
                + " WHERE o.player=? AND ((o.kind='UPGRADE' AND o.status='COMMITTED')"
                + " OR (o.kind='DELIVERY' AND o.status='COMPLETE') OR o.status='DISCARDED')";
        Set<NativeReceipt> confirmed = new HashSet<>();
        try (var statement = statement(query, bindings.toArray()); var rows = statement.executeQuery()) {
            while (rows.next()) confirmed.add(new NativeReceipt(UUID.fromString(rows.getString(1)), Kind.valueOf(rows.getString(2))));
        }
        return Set.copyOf(confirmed);
    }

    /** Optional housekeeping: only completed operations without remaining items are removed. */
    public synchronized int pruneCompletedBefore(long cutoffMillis) throws SQLException {
        validateTime(cutoffMillis, 0); ensureOpen();
        return update("DELETE FROM kit_operations WHERE created<? AND status IN ('COMMITTED','COMPLETE','CANCELLED')"
                + " AND NOT EXISTS (SELECT 1 FROM kit_items WHERE operation=kit_operations.id)"
                + " AND NOT EXISTS (SELECT 1 FROM kit_command_rewards WHERE operation=kit_operations.id)", cutoffMillis);
    }

    public synchronized List<PendingCommand> commandRewards(UUID player, String status) throws SQLException {
        Objects.requireNonNull(player); ensureOpen();
        if (!java.util.Set.of("PENDING", "REVIEW", "COMPLETE", "IN_FLIGHT", "CANCELLED").contains(status)) throw new IllegalArgumentException("Unknown reward state");
        List<PendingCommand> result = new ArrayList<>();
        try (var sql = statement("SELECT c.id,c.operation,c.kit,c.mode,c.command,c.status FROM kit_command_rewards c JOIN kit_operations o ON o.id=c.operation"
                + " WHERE c.player=? AND c.status=? ORDER BY o.created,o.id,c.sequence_no,c.id LIMIT 64", player.toString(), status);
             var rows = sql.executeQuery()) {
            while (rows.next()) result.add(new PendingCommand(rows.getString(1), rows.getString(2), player, rows.getString(3), rows.getString(4), rows.getString(5), rows.getString(6)));
        }
        return List.copyOf(result);
    }
    public synchronized boolean reserveCommand(String id) throws SQLException {
        return transaction(() -> update("UPDATE kit_command_rewards SET status='IN_FLIGHT' WHERE id=? AND status='PENDING'", id) == 1);
    }
    public synchronized void finishCommand(String id, boolean success, String reason) throws SQLException {
        validateText(reason, "command outcome", 1000);
        transaction(() -> {
            if (update("UPDATE kit_command_rewards SET status=?,note=? WHERE id=? AND status='IN_FLIGHT'", success ? "COMPLETE" : "REVIEW", reason, id) != 1)
                throw rejected(Reason.STATE, "Command reward is not reserved");
            return null;
        });
    }

    private void requireNoPending(UUID player, String kit) throws SQLException {
        if (scalar("SELECT COUNT(*) FROM kit_operations WHERE player=? AND kit=? AND status IN ('PREPARED','REVIEW')",
                player.toString(), kit) != 0)
            throw rejected(Reason.BUSY, "This kit has an incomplete operation; staff review may be required");
    }
    private void capacity(UUID player, List<Payload> items, int maxQueue) throws SQLException {
        long count = scalar("SELECT COUNT(*) FROM kit_items WHERE player=?", player.toString());
        long bytes = scalar("SELECT COALESCE(SUM(length(payload)),0) FROM kit_items WHERE player=?", player.toString());
        if (count + items.size() > maxQueue || bytes + payloadBytes(items) > MAX_PLAYER_BYTES)
            throw rejected(Reason.CAPACITY, "Claim storage is full; claim existing items or ask staff to review pending records");
    }
    private void ensureState(UUID player, String kit) throws SQLException {
        update("INSERT OR IGNORE INTO kit_state(player,kit) VALUES(?,?)", player.toString(), kit);
    }
    private long stateLong(UUID player, String kit, String column, long fallback) throws SQLException {
        // Column is an internal constant, never configuration or player input.
        try (var statement = statement("SELECT " + column + " FROM kit_state WHERE player=? AND kit=?", player.toString(), kit);
             var rows = statement.executeQuery()) { return rows.next() ? rows.getLong(1) : fallback; }
    }
    private void insertItems(UUID player, String id, String status, List<Payload> items) throws SQLException {
        try (var statement = connection.prepareStatement("INSERT INTO kit_items(player,slot,payload,status,operation) VALUES(?,?,?,?,?)")) {
            for (Payload item : items) {
                statement.setString(1, player.toString()); statement.setInt(2, item.slot());
                statement.setBytes(3, item.bytes); statement.setString(4, status); statement.setString(5, id); statement.addBatch();
            }
            statement.executeBatch();
        }
    }
    private record Operation(String player, String kit, Kind kind, String status, long oldCooldown,
                             long newCooldown, int oldTier, int newTier, String note) { }
    private Operation operation(String id, Kind kind) throws SQLException {
        Objects.requireNonNull(id, "id");
        try (var statement = statement("SELECT player,kit,kind,status,old_cooldown,new_cooldown,old_tier,new_tier,note"
                + " FROM kit_operations WHERE id=?", id); var row = statement.executeQuery()) {
            if (!row.next()) throw rejected(Reason.STATE, "Unknown kit operation");
            Operation result = new Operation(row.getString(1), row.getString(2), Kind.valueOf(row.getString(3)),
                    row.getString(4), row.getLong(5), row.getLong(6), row.getInt(7), row.getInt(8), row.getString(9));
            if (kind != null && result.kind != kind) throw rejected(Reason.STATE, "Wrong kit operation type");
            return result;
        }
    }
    private static void requireStatus(Operation operation, String expected) {
        if (!operation.status.equals(expected)) throw rejected(Reason.STATE, "Kit operation is " + operation.status + ", expected " + expected);
    }
    private static RejectedException rejected(Reason reason, String message) { return new RejectedException(reason, message); }
    private static void validateKit(String kit) {
        if (kit == null || !kit.matches("[a-z0-9][a-z0-9_-]{0,47}"))
            throw new IllegalArgumentException("Kit name must be 1..48 lowercase letters, digits, underscores or hyphens");
    }
    private static void validateTime(long time, long duration) {
        if (time < 0 || duration < 0 || time > Long.MAX_VALUE - duration)
            throw new IllegalArgumentException("Kit timestamps and durations must be non-negative and not overflow");
    }
    private static void validateQueueLimit(int maximum) {
        if (maximum < 1 || maximum > MAX_QUEUE_ITEMS) throw new IllegalArgumentException("Kit queue limit must be 1..2000");
    }
    private static void validateText(String text, String label, int maximum) {
        if (text == null || text.isBlank() || text.length() > maximum)
            throw new IllegalArgumentException(label + " must contain 1.." + maximum + " characters");
    }
    private static List<Payload> validatePayloads(List<Payload> items, int maximum, int maxBytes, boolean distinctSlots) {
        Objects.requireNonNull(items, "items");
        if (items.size() > maximum) throw new IllegalArgumentException("Too many kit item stacks");
        List<Payload> result = List.copyOf(items);
        if (payloadBytes(result) > maxBytes) throw new IllegalArgumentException("Kit item payloads exceed the byte limit");
        if (distinctSlots) {
            var slots = new HashSet<Integer>();
            for (Payload item : result) if (!slots.add(item.slot())) throw new IllegalArgumentException("Duplicate captured kit slot");
        }
        return result;
    }
    private static long payloadBytes(List<Payload> items) {
        long count = 0; for (Payload item : items) count += item.bytes.length; return count;
    }
    private PreparedStatement statement(String sql, Object... parameters) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(sql);
        try {
            for (int i = 0; i < parameters.length; i++) statement.setObject(i + 1, parameters[i]);
            return statement;
        } catch (SQLException | RuntimeException failure) { statement.close(); throw failure; }
    }
    private int update(String sql, Object... parameters) throws SQLException {
        try (var statement = statement(sql, parameters)) { return statement.executeUpdate(); }
    }
    private long scalar(String sql, Object... parameters) throws SQLException {
        try (var statement = statement(sql, parameters); ResultSet rows = statement.executeQuery()) {
            return rows.next() ? rows.getLong(1) : 0;
        }
    }
    @FunctionalInterface private interface Work<T> { T run() throws SQLException; }
    private <T> T transaction(Work<T> work) throws SQLException {
        ensureOpen(); connection.setAutoCommit(false);
        final T result;
        try {
            result = work.run(); connection.commit();
        } catch (SQLException | RuntimeException | Error failure) {
            try { connection.rollback(); }
            catch (SQLException rollback) {
                failure.addSuppressed(rollback); breakConnection(failure);
            }
            if (!broken) {
                try { connection.setAutoCommit(true); }
                catch (SQLException reset) { failure.addSuppressed(reset); breakConnection(failure); }
            }
            throw failure;
        }
        try { connection.setAutoCommit(true); }
        catch (SQLException reset) { breakConnection(reset); throw reset; }
        return result;
    }
    private void breakConnection(Throwable failure) {
        // A failed rollback must never be followed by setAutoCommit(true), which could commit
        // partially completed work. Retain the process lock until normal lifecycle cleanup.
        broken = true;
        try { connection.close(); } catch (SQLException close) { failure.addSuppressed(close); }
    }
    private void ensureOpen() throws SQLException {
        if (closed || broken) throw new SQLException("Kit ledger is " + (closed ? "closed" : "unavailable after a storage failure"));
    }

    @Override public synchronized void close() throws SQLException {
        if (closed) return;
        closed = true;
        SQLException failure = null;
        try { connection.close(); } catch (SQLException close) { failure = close; }
        try { fileLock.release(); } catch (IOException close) {
            if (failure == null) failure = new SQLException("Cannot release kit ledger lock", close); else failure.addSuppressed(close);
        }
        try { lockChannel.close(); } catch (IOException close) {
            if (failure == null) failure = new SQLException("Cannot close kit ledger lock", close); else failure.addSuppressed(close);
        }
        if (failure != null) throw failure;
    }
}
