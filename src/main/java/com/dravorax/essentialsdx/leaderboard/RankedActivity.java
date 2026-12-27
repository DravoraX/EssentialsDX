package com.dravorax.essentialsdx.leaderboard;

import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.UUID;
import java.util.function.Consumer;

public record RankedActivity(UUID id, String name, long value) {
    public static final Comparator<RankedActivity> ORDER = Comparator.comparingLong(RankedActivity::value)
            .reversed().thenComparing(row -> row.id().toString());

    /** Retain just the requested rows even when a Standalone profile file contains many players. */
    public static List<RankedActivity> top(int limit, Consumer<Consumer<RankedActivity>> rows) {
        int maximum = Math.clamp(limit, 1, 100);
        var best = new PriorityQueue<RankedActivity>(maximum, ORDER.reversed());
        rows.accept(row -> {
            if (row.value <= 0) return;
            if (best.size() < maximum) {
                best.add(row);
            } else if (ORDER.compare(row, best.element()) < 0) {
                best.remove();
                best.add(row);
            }
        });
        return best.stream().sorted(ORDER).toList();
    }
}
