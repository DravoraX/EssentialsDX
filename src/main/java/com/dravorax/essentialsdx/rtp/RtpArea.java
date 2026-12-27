package com.dravorax.essentialsdx.rtp;

import java.util.Optional;
import java.util.random.RandomGenerator;

/** Immutable geometry snapshot. Candidate selection never reads or loads world data. */
record RtpArea(double centerX, double centerZ, double minimum, double maximum) {
    private static final double WORLD_LIMIT = 30_000_000.0;

    static Optional<RtpArea> create(double centerX, double centerZ, double borderSize,
                                   double minimum, double maximum) {
        if (!Double.isFinite(centerX) || !Double.isFinite(centerZ) || !Double.isFinite(borderSize)
                || !Double.isFinite(minimum) || !Double.isFinite(maximum) || minimum < 0) {
            return Optional.empty();
        }
        // Use an inscribed circle with the existing sixteen-block border safety margin.
        // An impossible annulus must never be made "valid" by reducing the owner's minimum.
        double safeMaximum = Math.min(maximum, borderSize / 2.0 - 16.0);
        return safeMaximum > minimum
                ? Optional.of(new RtpArea(centerX, centerZ, minimum, safeMaximum)) : Optional.empty();
    }

    Optional<Column> sample(RandomGenerator random) {
        // Snapping to a block centre can cross either radius. Rejection sampling preserves
        // both bounds, including off-centre borders, without unbounded retries.
        for (int attempt = 0; attempt < 32; attempt++) {
            double radius = Math.sqrt(random.nextDouble(minimum * minimum, maximum * maximum));
            double angle = random.nextDouble(Math.PI * 2.0);
            double x = Math.floor(centerX + Math.cos(angle) * radius);
            double z = Math.floor(centerZ + Math.sin(angle) * radius);
            if (x < -WORLD_LIMIT || x >= WORLD_LIMIT || z < -WORLD_LIMIT || z >= WORLD_LIMIT) continue;
            double dx = x + .5 - centerX, dz = z + .5 - centerZ;
            double distanceSquared = dx * dx + dz * dz;
            if (distanceSquared >= minimum * minimum && distanceSquared <= maximum * maximum) {
                return Optional.of(new Column((int) x, (int) z));
            }
        }
        return Optional.empty();
    }

    record Column(int x, int z) { }
}
