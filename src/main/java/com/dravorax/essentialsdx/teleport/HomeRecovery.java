package com.dravorax.essentialsdx.teleport;

import java.util.*;
import org.bukkit.Location;

/** Pure, bounded search ordering; never edits a repository or reads world blocks. */
final class HomeRecovery {
    private HomeRecovery() { }
    static List<Location> columns(Location original, int radius) {
        int bounded = Math.max(0, Math.min(4, radius));
        var offsets = new ArrayList<int[]>();
        for (int x = -bounded; x <= bounded; x++) for (int z = -bounded; z <= bounded; z++) offsets.add(new int[]{x, z});
        offsets.sort(Comparator.comparingInt((int[] p) -> p[0] * p[0] + p[1] * p[1])
                .thenComparingInt(p -> p[0]).thenComparingInt(p -> p[1]));
        return offsets.stream().map(p -> original.clone().add(p[0], 0, p[1])).toList();
    }
}
