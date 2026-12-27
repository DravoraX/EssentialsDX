package com.dravorax.essentialsdx.diagnostics;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/** Fixed-name, bounded diagnostics. Values represent this plugin's measured operations, not estimated memory. */
public final class OperationMetrics {
    private static final ConcurrentHashMap<String, OperationMetrics> METRICS = new ConcurrentHashMap<>();
    private final String name;
    private final LongAdder count = new LongAdder();
    private final LongAdder nanos = new LongAdder();
    private final LongAdder slow = new LongAdder();
    private final LongAdder failures = new LongAdder();
    private final AtomicLong maximum = new AtomicLong();
    private final AtomicLong last = new AtomicLong();
    private final AtomicInteger queued = new AtomicInteger();
    private OperationMetrics(String name) { this.name = name; }
    public static OperationMetrics named(String name) {
        // Only internal constant names are accepted, never player IDs or arbitrary SQL.
        if (!List.of("locations-save", "economy-save", "moderation-save", "moderation-commit", "profiles-save",
                "speeds-save", "teleport-total", "sql-transaction", "configuration-save").contains(name)) throw new IllegalArgumentException("Unknown metric");
        return METRICS.computeIfAbsent(name, OperationMetrics::new);
    }
    public void queue() { queued.incrementAndGet(); }
    public void dequeue() { queued.updateAndGet(value -> Math.max(0, value - 1)); }
    public void record(long elapsed, boolean success) {
        elapsed = Math.max(0, elapsed); count.increment(); nanos.add(elapsed); last.set(elapsed);
        maximum.accumulateAndGet(elapsed, Math::max);
        if (elapsed >= 100_000_000L) slow.increment();
        if (!success) failures.increment();
    }
    public Snapshot snapshot() {
        long total = count.sum();
        return new Snapshot(name, total, total == 0 ? 0 : nanos.sum() / (double) total / 1_000_000,
                last.get() / 1_000_000.0, maximum.get() / 1_000_000.0, slow.sum(), failures.sum(), queued.get());
    }
    public static List<Snapshot> snapshots() {
        return METRICS.values().stream().map(OperationMetrics::snapshot)
                .sorted(java.util.Comparator.comparing(Snapshot::name)).toList();
    }
    public record Snapshot(String name, long count, double averageMs, double lastMs, double maximumMs,
                           long slowOver100Ms, long failures, int queued) { }
}
