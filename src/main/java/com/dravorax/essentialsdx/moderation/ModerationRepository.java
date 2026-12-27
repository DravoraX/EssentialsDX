package com.dravorax.essentialsdx.moderation;

import com.dravorax.essentialsdx.diagnostics.OperationMetrics;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.storage.AtomicYamlStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;
import org.bukkit.plugin.java.JavaPlugin;

/** Commit-before-publish. Hot event checks use the indexed cache, never a database connection.
 * Production mutations use bounded async entry points; disk I/O never holds the cache lock. */
public final class ModerationRepository implements AutoCloseable {
    private final PlatformScheduler scheduler;
    private final Path legacyFile;
    private final Path database;
    private final ReentrantReadWriteLock cacheLock = new ReentrantReadWriteLock();
    private final Map<UUID, PunishmentRecord> records = new LinkedHashMap<>();
    private final Map<UUID, HistoryArchive> archives = new HashMap<>();
    private final Map<UUID, Map<UUID, PunishmentRecord>> byPlayer = new HashMap<>();
    private final AtomicInteger pending = new AtomicInteger();
    private final OperationMetrics metrics = OperationMetrics.named("moderation-commit");
    private ModerationLedger ledger;
    private boolean closed;
    private boolean unhealthy;

    public ModerationRepository(JavaPlugin plugin, PlatformScheduler scheduler, String configuredFile) {
        this.scheduler = scheduler;
        Path root = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
        legacyFile = root.resolve(configuredFile).normalize();
        if (!legacyFile.startsWith(root) || legacyFile.equals(root))
            throw new IllegalArgumentException("Moderation storage path must remain inside the plugin data folder");
        database = legacyFile.resolveSibling(legacyFile.getFileName() + ".sqlite");
    }

    public synchronized void load() {
        if (ledger != null || closed) throw new IllegalStateException("Moderation storage already opened/closed");
        try {
            ledger = new ModerationLedger(database);
            List<PunishmentRecord> loaded = ledger.load();
            if (!ledger.initialized() && loaded.isEmpty() && ledger.auditCount() == 0 && Files.exists(legacyFile)) {
                if (!Files.isRegularFile(legacyFile)) throw new IllegalStateException("Moderation source is not a file");
                loaded = PunishmentCodec.decode(AtomicYamlStore.load(legacyFile));
                Path backup = legacyFile.resolveSibling(legacyFile.getFileName() + ".pre-sqlite-" + UUID.randomUUID() + ".bak");
                Files.copy(legacyFile, backup);
                if (Files.mismatch(legacyFile, backup) != -1) throw new IllegalStateException("Moderation migration backup verification failed");
                ledger.commit(loaded, "IMPORT");
            }
            ledger.initializedSuccessfully();
            var loadedArchives = ledger.loadArchives();
            var loadedById = new HashMap<UUID, PunishmentRecord>();
            loaded.forEach(record -> loadedById.put(record.id(), record));
            for (var archive : loadedArchives) {
                var record = loadedById.get(archive.punishmentId());
                if (record == null || !record.playerId().equals(archive.playerId()))
                    throw new IllegalStateException("Archive references a missing or different player's punishment");
            }
            cacheLock.writeLock().lock();
            try {
                loaded.forEach(this::index);
                loadedArchives.forEach(archive -> archives.put(archive.punishmentId(), archive));
            } finally { cacheLock.writeLock().unlock(); }
        } catch (Exception failure) {
            if (ledger != null) try { ledger.close(); } catch (Exception close) { failure.addSuppressed(close); }
            ledger = null;
            throw new IllegalStateException("Cannot safely load moderation. Original data preserved: " + database, failure);
        }
    }

    public CompletableFuture<PunishmentRecord> addDurably(PunishmentRecord record, List<PunishmentRecord> expectedHistory) {
        final long expires = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
        final var reviewed = expectedHistory == null ? null : List.copyOf(expectedHistory);
        return async(() -> {
            synchronized (this) {
                if (System.nanoTime() > expires) throw new ModerationDeniedException("Storage queue delay expired the review. No punishment applied; review again.");
                if (reviewed != null && !history(record.playerId()).equals(reviewed))
                    throw new ModerationDeniedException("History changed while saving. Reopen /punish and review again.");
                add(record); return record;
            }
        });
    }

    /** Blocking storage primitive: startup/tests or a repository worker only. */
    public synchronized void add(PunishmentRecord record) {
        ensureWritable();
        PunishmentRecord previous = records.get(record.id());
        if (previous != null) {
            if (previous.equals(record)) return;
            throw new IllegalArgumentException("Punishment ID already exists with different details");
        }
        commit(List.of(record), "ISSUE");
    }

    public CompletableFuture<Integer> revokeDurably(UUID playerId, Set<PunishmentType> types, String staffName,
                                                    String staffId, String reason, long now) {
        Set<PunishmentType> immutableTypes = Set.copyOf(types);
        long expires = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
        return async(() -> {
            synchronized (this) {
                if (System.nanoTime() > expires) throw new ModerationDeniedException("Storage queue delay expired the review. No revocation applied; review again.");
                return revoke(playerId, immutableTypes, staffName, staffId, reason, now);
            }
        });
    }

    public int revoke(UUID playerId, Set<PunishmentType> types, String staffName, long now) {
        return revoke(playerId, types, staffName, "", "Legacy revocation", now);
    }

    public synchronized int revoke(UUID playerId, Set<PunishmentType> types, String staffName,
                                    String staffId, String reason, long now) {
        ensureWritable();
        var changes = history(playerId).stream().filter(r -> types.contains(r.type()) && r.effectiveAt(now))
                .map(r -> r.revoked(staffName, staffId, reason, now)).toList();
        commit(changes, "REVOKE"); return changes.size();
    }

    private void commit(List<PunishmentRecord> changes, String action) {
        long started = System.nanoTime(); boolean success = false;
        try {
            ledger.commit(changes, action);
            cacheLock.writeLock().lock();
            try { changes.forEach(this::index); } finally { cacheLock.writeLock().unlock(); }
            success = true;
        } catch (Exception failure) {
            // An uncertain COMMIT must not be retried blindly under a new record ID.
            unhealthy = true;
            throw new IllegalStateException("Moderation commit needs review; writes paused until restart. Inspect " + database, failure);
        } finally { metrics.record(System.nanoTime() - started, success); }
    }

    private <T> CompletableFuture<T> async(Supplier<T> action) {
        if (pending.incrementAndGet() > 128) {
            pending.decrementAndGet();
            return CompletableFuture.failedFuture(new ModerationDeniedException("Moderation storage is busy. No action queued."));
        }
        var result = new CompletableFuture<T>();
        metrics.queue();
        var settled = new java.util.concurrent.atomic.AtomicBoolean();
        Runnable finished = () -> { if (settled.compareAndSet(false, true)) { pending.decrementAndGet(); metrics.dequeue(); } };
        try {
            scheduler.runAsync(() -> {
                try { result.complete(action.get()); } catch (Exception failure) { result.completeExceptionally(failure); }
                finally { finished.run(); }
            }, () -> { result.completeExceptionally(new IllegalStateException("Server stopping; action not queued")); finished.run(); });
        } catch (RuntimeException failure) { result.completeExceptionally(failure); finished.run(); }
        return result;
    }

    public List<PunishmentRecord> history(UUID playerId) {
        cacheLock.readLock().lock();
        try { return byPlayer.getOrDefault(playerId, Map.of()).values().stream()
                .sorted(Comparator.comparingLong(PunishmentRecord::createdAtEpochMilli).reversed().thenComparing(PunishmentRecord::id)).toList(); }
        finally { cacheLock.readLock().unlock(); }
    }

    /** Active restrictions are always visible, including if an old archived record is reactivated. */
    public List<PunishmentRecord> visibleHistory(UUID playerId) {
        cacheLock.readLock().lock();
        try {
            long now = System.currentTimeMillis();
            return history(playerId).stream().filter(record -> !archives.containsKey(record.id()) || record.effectiveAt(now)).toList();
        } finally { cacheLock.readLock().unlock(); }
    }

    public Optional<HistoryArchive> archiveInfo(UUID punishmentId) {
        cacheLock.readLock().lock();
        try { return Optional.ofNullable(archives.get(punishmentId)); }
        finally { cacheLock.readLock().unlock(); }
    }

    public CompletableFuture<Integer> archiveDurably(UUID player, List<PunishmentRecord> reviewed,
                                                     UUID operation, UUID actor, String actorName, String reason) {
        long now = System.currentTimeMillis();
        return archiveDurably(player, reviewed, operation, actor, actorName, reason, reviewed.stream()
                .filter(record -> !record.effectiveAt(now)).map(PunishmentRecord::id).collect(java.util.stream.Collectors.toUnmodifiableSet()));
    }

    public CompletableFuture<Integer> archiveDurably(UUID player, List<PunishmentRecord> reviewed,
                                                     UUID operation, UUID actor, String actorName, String reason, Set<UUID> selected) {
        var snapshot = List.copyOf(reviewed);
        var reviewedIds = Set.copyOf(selected);
        // Validate caller-supplied audit text before admission, not after beginning a transaction.
        var template = new HistoryArchive(operation, operation, player, actor, actorName, reason, System.currentTimeMillis());
        return caseWork(() -> {
            if (!visibleHistory(player).equals(snapshot)) throw new ModerationDeniedException("History changed. Review /clearhistory again.");
            long now = System.currentTimeMillis();
            var changes = snapshot.stream().filter(record -> reviewedIds.contains(record.id())
                            && !record.effectiveAt(now) && !archives.containsKey(record.id()))
                    .map(record -> new HistoryArchive(record.id(), operation, player, actor, template.actorName(), template.reason(), now)).toList();
            if (changes.isEmpty()) throw new ModerationDeniedException("No inactive records to archive. Active punishments cannot be hidden.");
            if (changes.size() != reviewedIds.size()) throw new ModerationDeniedException("Reviewed archive selection changed. Review again.");
            if (changes.size() > 1000) throw new ModerationDeniedException("More than 1000 records: owner storage review required; nothing archived.");
            ledger.archive(changes);
            cacheLock.writeLock().lock();
            try { changes.forEach(change -> archives.put(change.punishmentId(), change)); }
            finally { cacheLock.writeLock().unlock(); }
            return changes.size();
        });
    }

    public Optional<PunishmentRecord> active(UUID playerId, Set<PunishmentType> types, long now) {
        cacheLock.readLock().lock();
        try { return byPlayer.getOrDefault(playerId, Map.of()).values().stream()
                .filter(r -> types.contains(r.type()) && r.effectiveAt(now)).max(Comparator.comparingLong(PunishmentRecord::createdAtEpochMilli)); }
        finally { cacheLock.readLock().unlock(); }
    }

    public int activeCount() {
        long now = System.currentTimeMillis(); cacheLock.readLock().lock();
        try { return (int) records.values().stream().filter(r -> r.effectiveAt(now)).count(); }
        finally { cacheLock.readLock().unlock(); }
    }

    public CompletableFuture<CaseRecord> report(CaseRecord report, int maximum, long windowMillis) {
        if (maximum < 1 || maximum > 100 || windowMillis < 1_000 || windowMillis > 86_400_000)
            throw new IllegalArgumentException("Invalid report rate limit");
        return caseWork(() -> {
            var existing = ledger.caseById(report.id());
            if (existing.isPresent()) {
                if (existing.get().equals(report)) return existing.get();
                throw new ModerationDeniedException("Case ID already exists with different details.");
            }
            // caseWork serializes this check and the commit. Closed reports still
            // count and retrying an identical case ID never uses another slot.
            var boundary = ledger.reportLimitTimestamp(report.reporterId(), report.createdAt() - windowMillis, maximum);
            if (boundary.isPresent()) {
                long elapsed = Math.max(0, report.createdAt() - boundary.getAsLong());
                long waitSeconds = (windowMillis - elapsed + 999) / 1_000;
                throw new ModerationDeniedException("Report limit reached. Wait " + waitSeconds + "s before sending another report.");
            }
            ledger.saveCase(report, report.reporterId(), report.reporterName(), "REPORT", report.reason());
            return report;
        });
    }

    public CompletableFuture<Optional<CaseRecord>> caseById(UUID id) { return caseWork(() -> ledger.caseById(id)); }
    /** Installed after migration; imports never generate historical Discord notifications. */
    public synchronized void notificationPolicy(Supplier<com.dravorax.essentialsdx.discord.ModerationNoticePolicy> policy) {
        ensureWritable(); ledger.notificationPolicy(policy);
    }
    public CompletableFuture<Optional<com.dravorax.essentialsdx.discord.ModerationOutbox.Notice>> claimNotice(
            com.dravorax.essentialsdx.discord.ModerationNoticePolicy policy, long now, long reservationMillis) {
        return caseWork(() -> ledger.claimNotice(policy, now, reservationMillis));
    }
    public CompletableFuture<Void> completeNotice(com.dravorax.essentialsdx.discord.ModerationOutbox.Notice notice,
                                                   int status, long nextAt) {
        return caseWork(() -> { ledger.completeNotice(notice, status, nextAt); return null; });
    }
    public CompletableFuture<com.dravorax.essentialsdx.discord.ModerationOutbox.Statistics> noticeStatistics() {
        return caseWork(ledger::noticeStatistics);
    }
    public CompletableFuture<List<CaseRecord>> cases(int page) { return caseWork(() -> ledger.cases(page)); }
    public CompletableFuture<List<CaseRecord.Event>> caseEvents(UUID id) { return caseWork(() -> ledger.caseEvents(id)); }
    public CompletableFuture<CasePage<CaseRecord>> casePage(String status, int page, int size) {
        validatePage(page, size);
        if (!Set.of("OPEN", "CLOSED", "ALL").contains(status)) throw new IllegalArgumentException("Invalid case status");
        return caseWork(() -> ledger.casePage(status, page, size));
    }
    public CompletableFuture<CasePage<CaseRecord.Event>> caseEventPage(UUID id, int page, int size) {
        java.util.Objects.requireNonNull(id); validatePage(page, size);
        return caseWork(() -> ledger.caseEventPage(id, page, size));
    }
    private static void validatePage(int page, int size) {
        if (page < 0 || page == Integer.MAX_VALUE || size < 1 || size > 20) throw new IllegalArgumentException("Invalid case page bounds");
    }
    public CompletableFuture<CaseRecord> updateCase(UUID id, UUID actor, String actorName, String action, String detail) {
        return updateCase(id, actor, actorName, action, detail, 0);
    }
    /** GUI reviews compare an exact revision on the serialized SQL worker; zero keeps the legacy command API. */
    public CompletableFuture<CaseRecord> updateCase(UUID id, UUID actor, String actorName, String action, String detail, int expectedRevision) {
        if (expectedRevision < 0) throw new IllegalArgumentException("Invalid case review revision");
        if (!Set.of("ASSIGN", "NOTE", "EVIDENCE", "APPEAL", "CLOSE", "REOPEN").contains(action))
            return CompletableFuture.failedFuture(new IllegalArgumentException("Unsupported case action"));
        final String safeName = CaseRecord.text(actorName, 64, false);
        final String safeDetail = CaseRecord.text(detail, action.equals("EVIDENCE") ? 2000 : 1000, false);
        if (action.equals("ASSIGN")) UUID.fromString(safeDetail); // reject user input before entering storage
        return caseWork(() -> {
            var current = ledger.caseById(id).orElseThrow(() -> new ModerationDeniedException("Case not found."));
            if (expectedRevision > 0 && current.revision() != expectedRevision)
                throw new ModerationDeniedException("Case changed during review. Nothing applied; reopen the case and review again.");
            var next = current.changed(action, safeDetail, System.currentTimeMillis());
            ledger.saveCase(next, actor, safeName, action, safeDetail); return next;
        });
    }

    @FunctionalInterface private interface CaseWork<T> { T run() throws Exception; }
    private <T> CompletableFuture<T> caseWork(CaseWork<T> work) {
        long expires = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
        return async(() -> {
            synchronized (this) {
                ensureWritable();
                if (System.nanoTime() > expires) throw new ModerationDeniedException("Case queue is busy. Nothing applied; review and retry.");
                long start = System.nanoTime(); boolean success = false;
                try { T result = work.run(); success = true; return result; }
                catch (ModerationDeniedException denial) { throw denial; }
                catch (Exception failure) { unhealthy = true; throw new IllegalStateException("Case storage needs review; do not repeat blindly", failure); }
                finally { metrics.record(System.nanoTime() - start, success); }
            }
        });
    }

    private void index(PunishmentRecord record) {
        records.put(record.id(), record);
        byPlayer.computeIfAbsent(record.playerId(), ignored -> new LinkedHashMap<>()).put(record.id(), record);
    }

    private void ensureWritable() {
        if (ledger == null || closed || unhealthy) throw new IllegalStateException("Moderation storage unavailable; review storage and restart");
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        if (ledger != null) try { ledger.close(); } catch (Exception failure) { throw new IllegalStateException("Moderation close failed", failure); }
    }
}
