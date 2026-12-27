package com.dravorax.essentialsdx.storage;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * Crash-recoverable file groups, not a filesystem-wide atomic rename. Call off-thread.
 * PREPARED is undone before startup reads; COMMITTED is finished. Unexpected external
 * edits stop recovery without overwriting them. This is not a power-loss guarantee.
 */
public final class FileTransactionJournal {
    public static final String JOURNAL = "recovery/file-transactions.sqlite";
    private static final int MAX_FILES = 128;
    private static final int MAX_FILE_BYTES = 64 * 1024 * 1024;
    private static final long MAX_TOTAL_BYTES = 256L * 1024 * 1024;
    private final Path root;
    private final Checkpoint checkpoint;
    private boolean ready;
    private boolean paused;
    private volatile boolean recoveryRequired;

    /** Lock-free diagnostic: never wait for a disk writer on a region thread. */
    public boolean recoveryRequired() { return recoveryRequired; }

    public record Change(String path, String before, String after) { }
    public record Recovery(String id, String outcome, int files) { }
    private record Entry(String path, byte[] before, byte[] after) { }
    @FunctionalInterface interface Checkpoint { void reached(String phase, int index) throws IOException; }

    public static final class RecoveryRequiredException extends IOException {
        private static final long serialVersionUID = 1L;
        RecoveryRequiredException(String message, Throwable cause) { super(message, cause); }
    }

    public FileTransactionJournal(Path root) { this(root, (phase, index) -> { }); }
    FileTransactionJournal(Path root, Checkpoint checkpoint) {
        this.root = root.toAbsolutePath().normalize();
        this.checkpoint = checkpoint;
    }

    public synchronized void requireReady() throws IOException {
        if (!ready || paused) throw new IOException("Configuration writes are paused. Stop the server, back up the plugin folder, "
                + "and restart to recover " + JOURNAL + "; do not delete the journal.");
    }

    /** Startup only, before defaults, configuration, locations or other repositories are loaded. */
    public synchronized Recovery recover() throws IOException {
        if (ready) { requireReady(); return new Recovery("", "NONE", 0); }
        try (Connection db = open()) {
            String id; String state;
            try (var query = db.createStatement(); var rows = query.executeQuery("SELECT id,state FROM edx_file_transaction WHERE slot=1")) {
                if (!rows.next()) {
                    try (var entries = db.createStatement(); var count = entries.executeQuery("SELECT COUNT(*) FROM edx_file_entries")) {
                        if (!count.next() || count.getLong(1) != 0) throw new IOException("Orphaned file recovery entries; startup stopped, journal preserved.");
                    }
                    ready = true; return new Recovery("", "NONE", 0);
                }
                id = rows.getString(1); state = rows.getString(2);
            }
            if (!state.equals("PREPARED") && !state.equals("COMMITTED")) throw new IOException("Unknown recovery state; original journal preserved.");
            List<Entry> entries = readEntries(db);
            // Validate the entire set first: do not undo half a group before discovering a conflict.
            checkCurrent(entries, false);
            for (int i = 0; i < entries.size(); i++) {
                Entry entry = entries.get(i);
                byte[] wanted = state.equals("COMMITTED") ? entry.after : entry.before;
                Path target = target(entry.path);
                byte[] current = read(target);
                if (!Arrays.equals(current, entry.before) && !Arrays.equals(current, entry.after)) throw conflict(entry.path);
                if (!Arrays.equals(current, wanted)) replace(target, wanted);
                checkpoint.reached("RECOVERED_FILE", i);
            }
            verify(entries, state.equals("COMMITTED"));
            finish(db);
            ready = true;
            return new Recovery(id, state.equals("COMMITTED") ? "COMPLETED" : "ROLLED_BACK", entries.size());
        } catch (SQLException failure) {
            ready = false;
            throw new IOException("Cannot recover " + JOURNAL + "; startup stopped and original data preserved.", failure);
        }
    }

    /** Compare reviewed bytes, journal the whole group, force each replacement, then commit the decision. */
    public synchronized void commit(List<Change> changes) throws IOException {
        requireReady();
        if (changes.isEmpty()) return;
        if (changes.size() > MAX_FILES) throw new IOException("A file transaction may contain at most " + MAX_FILES + " files.");
        List<Entry> entries = new ArrayList<>();
        for (Change change : changes) {
            if (change.after == null) throw new IOException("File transaction cannot delete a managed file.");
            if (change.after.length() > MAX_FILE_BYTES || change.before != null && change.before.length() > MAX_FILE_BYTES)
                throw new IOException("File transaction content is too large.");
            entries.add(new Entry(change.path, bytes(change.before), bytes(change.after)));
        }
        validateEntries(entries);
        checkCurrent(entries, true);
        try (Connection db = open()) {
            try (var query = db.createStatement(); var rows = query.executeQuery("SELECT COUNT(*) FROM edx_file_transaction")) {
                if (rows.next() && rows.getInt(1) != 0) {
                    paused = true;
                    throw new IOException("An unresolved file transaction exists. Restart to recover before saving again.");
                }
            }
            // From this point even a failed JDBC acknowledgement may have committed the journal.
            paused = true;
            prepare(db, entries);
            checkpoint.reached("PREPARED", -1);
            for (int i = 0; i < entries.size(); i++) {
                Entry entry = entries.get(i);
                Path destination = target(entry.path);
                if (!Arrays.equals(read(destination), entry.before)) throw conflict(entry.path);
                replace(destination, entry.after);
                checkpoint.reached("REPLACED_FILE", i);
            }
            verify(entries, true);
            try (var sql = db.createStatement()) {
                if (sql.executeUpdate("UPDATE edx_file_transaction SET state='COMMITTED' WHERE slot=1 AND state='PREPARED'") != 1)
                    throw new SQLException("Missing prepared transaction");
            }
            checkpoint.reached("COMMITTED", -1);
            finish(db);
        } catch (SQLException | IOException | RuntimeException failure) {
            if (!paused && failure instanceof IOException io) throw io;
            if (!paused) throw new IOException("Cannot open file recovery storage; no files were changed.", failure);
            recoveryRequired = true;
            throw new RecoveryRequiredException("Save not confirmed. Runtime settings were not published; file recovery is required. "
                    + "Stop the server, back up its plugin folder and restart. Preserve " + JOURNAL + ".", failure);
        }
        paused = false;
    }

    private Connection open() throws IOException, SQLException {
        Files.createDirectories(root);
        Path database = root.resolve(JOURNAL);
        safeAncestors(database);
        Files.createDirectories(database.getParent());
        safeAncestors(database);
        safeAncestors(database.resolveSibling(database.getFileName() + "-wal"));
        safeAncestors(database.resolveSibling(database.getFileName() + "-shm"));
        if (Files.exists(database, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(database, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Recovery database is not a regular file.");
        Connection db = DriverManager.getConnection("jdbc:sqlite:" + database);
        try (var sql = db.createStatement()) {
            sql.execute("PRAGMA busy_timeout=5000");
            sql.execute("PRAGMA journal_mode=WAL");
            sql.execute("PRAGMA synchronous=FULL");
            sql.execute("PRAGMA secure_delete=ON"); // Recovery snapshots may contain private configuration.
            sql.execute("CREATE TABLE IF NOT EXISTS edx_file_schema (version INTEGER NOT NULL)");
            sql.execute("INSERT INTO edx_file_schema SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM edx_file_schema)");
            try (var rows = sql.executeQuery("SELECT version FROM edx_file_schema")) {
                if (!rows.next() || rows.getInt(1) != 1 || rows.next()) throw new SQLException("Unsupported file recovery schema");
            }
            sql.execute("CREATE TABLE IF NOT EXISTS edx_file_transaction (slot INTEGER PRIMARY KEY CHECK(slot=1), id TEXT NOT NULL, state TEXT NOT NULL)");
            sql.execute("CREATE TABLE IF NOT EXISTS edx_file_entries (position INTEGER PRIMARY KEY, path TEXT UNIQUE NOT NULL, "
                    + "previous BLOB, proposed BLOB NOT NULL, previous_hash TEXT NOT NULL, proposed_hash TEXT NOT NULL)");
            return db;
        } catch (SQLException | RuntimeException failure) { db.close(); throw failure; }
    }

    private static void prepare(Connection db, List<Entry> entries) throws SQLException {
        db.setAutoCommit(false);
        try (var header = db.prepareStatement("INSERT INTO edx_file_transaction(slot,id,state) VALUES(1,?,'PREPARED')");
             var insert = db.prepareStatement("INSERT INTO edx_file_entries(position,path,previous,proposed,previous_hash,proposed_hash) VALUES(?,?,?,?,?,?)")) {
            header.setString(1, UUID.randomUUID().toString()); header.executeUpdate();
            for (int i = 0; i < entries.size(); i++) {
                Entry entry = entries.get(i);
                insert.setInt(1, i); insert.setString(2, entry.path); insert.setBytes(3, entry.before); insert.setBytes(4, entry.after);
                insert.setString(5, digest(entry.before)); insert.setString(6, digest(entry.after)); insert.executeUpdate();
            }
            db.commit();
        } catch (SQLException | RuntimeException failure) { rollback(db, failure); throw failure; }
        finally { if (!db.isClosed()) db.setAutoCommit(true); }
    }

    private List<Entry> readEntries(Connection db) throws SQLException, IOException {
        List<Entry> entries = new ArrayList<>();
        // Reject oversized/corrupt payloads before asking JDBC to allocate their byte arrays.
        try (var sql = db.createStatement(); var sizes = sql.executeQuery("SELECT COUNT(*), MAX(COALESCE(length(previous),0)), "
                + "MAX(length(proposed)), SUM(COALESCE(length(previous),0)+length(proposed)) FROM edx_file_entries")) {
            if (!sizes.next() || sizes.getLong(1) < 1 || sizes.getLong(1) > MAX_FILES
                    || sizes.getLong(2) > MAX_FILE_BYTES || sizes.getLong(3) > MAX_FILE_BYTES || sizes.getLong(4) > MAX_TOTAL_BYTES)
                throw new IOException("Invalid or oversized file recovery payload; journal preserved.");
        }
        try (var sql = db.createStatement(); var rows = sql.executeQuery("SELECT position,path,previous,proposed,previous_hash,proposed_hash FROM edx_file_entries ORDER BY position LIMIT 129")) {
            while (rows.next()) {
                if (rows.getInt(1) != entries.size()) throw new IOException("Invalid file recovery sequence; journal preserved.");
                byte[] before = rows.getBytes(3), after = rows.getBytes(4);
                if (after == null || !digest(before).equals(rows.getString(5)) || !digest(after).equals(rows.getString(6)))
                    throw new IOException("File recovery checksum mismatch; journal preserved.");
                entries.add(new Entry(rows.getString(2), before, after));
            }
        }
        validateEntries(entries);
        return entries;
    }

    private void validateEntries(List<Entry> entries) throws IOException {
        if (entries.isEmpty() || entries.size() > MAX_FILES) throw new IOException("Invalid file recovery entry count.");
        long bytes = 0;
        var paths = new HashSet<Path>();
        for (Entry entry : entries) {
            Path path = target(entry.path);
            if (!paths.add(path)) throw new IOException("Duplicate file recovery target: " + entry.path);
            for (Path other : paths) {
                if (!other.equals(path) && Files.exists(other) && Files.exists(path) && Files.isSameFile(other, path))
                    throw new IOException("Aliased file recovery targets are not supported.");
            }
            if (entry.after.length > MAX_FILE_BYTES || entry.before != null && entry.before.length > MAX_FILE_BYTES)
                throw new IOException("Recovery file exceeds the 64 MiB limit: " + entry.path);
            bytes += entry.after.length + (entry.before == null ? 0L : entry.before.length);
            if (bytes > MAX_TOTAL_BYTES) throw new IOException("Recovery group exceeds the 256 MiB limit.");
        }
    }

    private void checkCurrent(List<Entry> entries, boolean reviewedOnly) throws IOException {
        for (Entry entry : entries) {
            byte[] current = read(target(entry.path));
            if (!Arrays.equals(current, entry.before) && (reviewedOnly || !Arrays.equals(current, entry.after)))
                throw conflict(entry.path);
        }
    }
    private void verify(List<Entry> entries, boolean after) throws IOException {
        for (Entry entry : entries) if (!Arrays.equals(read(target(entry.path)), after ? entry.after : entry.before))
            throw new IOException("File verification failed: " + entry.path + "; journal preserved.");
    }
    private static IOException conflict(String path) {
        return new IOException("File differs from the reviewed/recovery snapshots: " + path
                + ". Nothing should be overwritten manually until the plugin folder and recovery journal are backed up.");
    }
    private Path target(String name) throws IOException {
        if (name == null || name.isBlank() || name.startsWith("/") || name.contains("\\") || name.contains(":")
                || name.codePoints().anyMatch(Character::isISOControl)) throw new IOException("Invalid file recovery target.");
        final Path relative;
        try { relative = Path.of(name); }
        catch (java.nio.file.InvalidPathException invalid) { throw new IOException("Invalid file recovery path.", invalid); }
        if (relative.isAbsolute() || !relative.normalize().equals(relative)
                || !relative.toString().replace('\\', '/').equals(name)) throw new IOException("Invalid file recovery path.");
        String first = relative.getName(0).toString();
        if (first.equalsIgnoreCase("recovery") || first.equalsIgnoreCase("backups")) throw new IOException("Reserved file recovery target.");
        for (Path part : relative) {
            String text = part.toString();
            if (text.endsWith(".") || text.endsWith(" ") || text.matches("(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?"))
                throw new IOException("Non-portable file recovery target.");
        }
        Path result = root.resolve(relative).normalize();
        if (!result.startsWith(root) || result.equals(root)) throw new IOException("File recovery path leaves the plugin directory.");
        safeAncestors(result);
        return result;
    }
    private void safeAncestors(Path target) throws IOException {
        Path current = root;
        Path realRoot = Files.exists(root) ? root.toRealPath() : root;
        for (Path part : root.relativize(target)) {
            current = current.resolve(part);
            if (Files.isSymbolicLink(current)) throw new IOException("Recovery refuses symbolic links: " + root.relativize(current));
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS) && !current.toRealPath().startsWith(realRoot))
                throw new IOException("Recovery path resolves outside the plugin directory.");
        }
    }
    private static byte[] read(Path path) throws IOException {
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > MAX_FILE_BYTES)
            throw new IOException("Recovery target is not a regular file within the 64 MiB limit: " + path.getFileName());
        return Files.readAllBytes(path);
    }
    private void replace(Path path, byte[] data) throws IOException {
        safeAncestors(path);
        if (data == null) { Files.deleteIfExists(path); return; }
        Files.createDirectories(path.getParent()); safeAncestors(path);
        Path temporary = Files.createTempFile(path.getParent(), ".edx-transaction-", ".tmp");
        try {
            try (var output = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(data);
                while (buffer.hasRemaining()) output.write(buffer);
                output.force(true);
            }
            // Fail safely on filesystems without atomic replacement rather than allowing a torn target.
            AtomicYamlStore.moveWithRetry(temporary, path);
        } finally { Files.deleteIfExists(temporary); }
    }
    private static void finish(Connection db) throws SQLException {
        db.setAutoCommit(false);
        try (var sql = db.createStatement()) {
            sql.executeUpdate("DELETE FROM edx_file_entries");
            sql.executeUpdate("DELETE FROM edx_file_transaction");
            db.commit();
        } catch (SQLException failure) { rollback(db, failure); throw failure; }
        finally { if (!db.isClosed()) db.setAutoCommit(true); }
    }
    private static void rollback(Connection db, Throwable failure) {
        try { db.rollback(); }
        catch (SQLException rollback) {
            failure.addSuppressed(rollback);
            try { db.close(); } catch (SQLException close) { failure.addSuppressed(close); }
        }
    }
    private static byte[] bytes(String value) { return value == null ? null : value.getBytes(StandardCharsets.UTF_8); }
    private static String digest(byte[] value) {
        if (value == null) return "ABSENT";
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
