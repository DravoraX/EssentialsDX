package com.dravorax.essentialsdx.menu;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Native nine-column rows: each home has one aligned management button below it. */
public final class HomeMenuLayout {
    private HomeMenuLayout() { }
    public record Pair(int home, int manage) { }

    public static List<Pair> pairs(List<Integer> configured, int size, int count, Set<Integer> reserved) {
        var used = new java.util.HashSet<>(reserved);
        var result = new ArrayList<Pair>();
        for (Integer slot : configured) {
            if (slot == null || slot < 9 || slot > size - 19 || used.contains(slot) || used.contains(slot + 9)) continue;
            result.add(new Pair(slot, slot + 9)); used.add(slot); used.add(slot + 9);
        }
        if (!result.isEmpty()) return List.copyOf(result);
        int columns = Math.max(1, Math.min(7, count));
        int start = (9 - columns) / 2;
        for (int column = start; column < start + columns; column++) {
            int slot = 9 + column;
            if (!used.contains(slot) && !used.contains(slot + 9)) result.add(new Pair(slot, slot + 9));
        }
        return List.copyOf(result);
    }

    public static int visibleCount(int saved, int allowance, int unlimitedSlots) {
        int available = allowance == Integer.MAX_VALUE ? Math.max(saved + 1, unlimitedSlots) : allowance;
        return Math.max(saved, Math.max(0, available));
    }
}
