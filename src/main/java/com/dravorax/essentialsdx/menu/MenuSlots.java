package com.dravorax.essentialsdx.menu;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.configuration.ConfigurationSection;

/** Keeps content pagination valid when an owner shrinks or empties a menu layout. */
public final class MenuSlots {
    private static final List<Integer> SPACED = List.of(10, 12, 14, 16, 28, 30, 32, 34);

    private MenuSlots() { }

    /** Sparse native rows; a short collection stays centered instead of hugging slot zero. */
    public static List<Integer> centered(int count, int size) {
        int capacity = size >= 45 ? 8 : 4;
        int visible = Math.max(1, Math.min(capacity, count));
        var result = new java.util.ArrayList<Integer>();
        for (int row = 0; row < (visible + 3) / 4; row++) {
            int columns = Math.min(4, visible - row * 4);
            int first = 4 - (columns - 1);
            for (int column = 0; column < columns; column++) result.add(9 + row * 18 + first + column * 2);
        }
        return List.copyOf(result);
    }

    static List<Integer> content(final List<Integer> configured, final int size) {
        return content(configured, size, Set.of());
    }

    public static List<Integer> content(final List<Integer> configured, final int size, final Set<Integer> reserved) {
        if (size < 27 || size > 54 || size % 9 != 0) {
            throw new IllegalArgumentException("Menu size must be 27, 36, 45, or 54");
        }
        final List<Integer> valid = configured.stream()
                .filter(slot -> slot != null && slot >= 0 && slot < size && !reserved.contains(slot)).distinct().toList();
        if (!valid.isEmpty()) return valid;
        final List<Integer> spaced = SPACED.stream().filter(slot -> slot < size && !reserved.contains(slot)).toList();
        if (!spaced.isEmpty()) return spaced;
        return java.util.stream.IntStream.range(0, size).filter(slot -> !reserved.contains(slot)).boxed().toList();
    }

    /** Keep each control visible when an owner shrinks a menu or chooses overlapping slots. */
    public static Map<String, Integer> controls(final ConfigurationSection file, final int size,
                                         final Map<String, Integer> defaults) {
        return controls(file, size, defaults, Set.of());
    }

    static Map<String, Integer> controls(final ConfigurationSection file, final int size,
                                         final Map<String, Integer> defaults, final Set<Integer> reserved) {
        final Map<String, Integer> result = new java.util.LinkedHashMap<>();
        final Set<Integer> occupied = new java.util.HashSet<>(reserved);
        for (final var entry : new java.util.TreeMap<>(defaults).entrySet()) {
            final int configured = file.getInt(entry.getKey() + "-slot", entry.getValue());
            // Preserve the column of footer controls from a six-row default layout.
            final int preferred = configured >= size && configured >= 45 && configured <= 53
                    ? size - 9 + configured % 9 : configured;
            result.put(entry.getKey(), claim(preferred, size, occupied));
        }
        return Map.copyOf(result);
    }

    static int claim(final int requested, final int size, final Set<Integer> occupied) {
        final int preferred = Math.max(0, Math.min(size - 1, requested));
        if (occupied.add(preferred)) return preferred;
        for (int slot = size - 1; slot >= 0; slot--) {
            if (occupied.add(slot)) return slot;
        }
        throw new IllegalArgumentException("Menu has more controls than available slots");
    }
}
