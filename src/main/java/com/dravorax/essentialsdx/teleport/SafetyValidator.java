package com.dravorax.essentialsdx.teleport;

import java.util.*;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

public final class SafetyValidator {
    private static final double EPSILON = 1.0e-7;
    public record Dimensions(double width, double height) {
        public static final Dimensions STANDING = new Dimensions(0.6, 1.8);
        public Dimensions {
            if (!Double.isFinite(width) || !Double.isFinite(height) || width <= 0 || height <= 0
                    || width > 16 || height > 32) throw new IllegalArgumentException("Unsupported player dimensions");
        }
        /** Call only on the player's owner thread. Reserve standing headroom even while crouching/gliding. */
        public static Dimensions capture(Player player) {
            BoundingBox bounds = player.getBoundingBox();
            if (bounds == null) return STANDING;
            double width = Math.max(bounds.getWidthX(), bounds.getWidthZ());
            return new Dimensions(width, Math.max(bounds.getHeight(), width * 3.0));
        }
        public boolean contains(Dimensions other) {
            return other.width <= width + EPSILON && other.height <= height + EPSILON;
        }
    }
    public record ChunkPosition(int x, int z) {
        public Location center(Location reference) {
            return new Location(reference.getWorld(), x * 16.0 + 8, reference.getY(), z * 16.0 + 8);
        }
    }
    @FunctionalInterface public interface ChunkAccess { boolean owns(int chunkX, int chunkZ); }
    private static final Set<Material> HAZARDS = Set.of(
            Material.LAVA,
            Material.FIRE,
            Material.SOUL_FIRE,
            Material.MAGMA_BLOCK,
            Material.CACTUS,
            Material.CAMPFIRE,
            Material.SOUL_CAMPFIRE,
            Material.SWEET_BERRY_BUSH,
            Material.POWDER_SNOW,
            Material.WITHER_ROSE,
            Material.NETHER_PORTAL, Material.END_PORTAL, Material.END_GATEWAY
    );

    /** Projecting shapes plus their neighbour context. No world reads. */
    public static List<ChunkPosition> chunks(Location location, Dimensions dimensions) {
        if (!finite(location)) return List.of();
        double half = dimensions.width / 2;
        int minX = ((int) Math.floor(location.getX() - half) - 2) >> 4;
        int maxX = ((int) Math.floor(location.getX() + half - EPSILON) + 2) >> 4;
        int minZ = ((int) Math.floor(location.getZ() - half) - 2) >> 4;
        int maxZ = ((int) Math.floor(location.getZ() + half - EPSILON) + 2) >> 4;
        var result = new ArrayList<ChunkPosition>();
        for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) result.add(new ChunkPosition(x, z));
        return List.copyOf(result);
    }

    /** Must succeed before any block or height-map lookup; never implicitly loads a neighbour chunk. */
    public boolean readable(Location location, Dimensions dimensions, ChunkAccess access) {
        if (!finite(location) || location.getWorld() == null) return false;
        for (var chunk : chunks(location, dimensions)) {
            if (!access.owns(chunk.x, chunk.z) || !location.getWorld().isChunkLoaded(chunk.x, chunk.z)) return false;
        }
        return true;
    }

    public boolean safe(Location location, Dimensions dimensions, ChunkAccess access) {
        if (!readable(location, dimensions, access)) return false;
        var world = location.getWorld();
        double half = dimensions.width / 2;
        double minX = location.getX() - half, maxX = location.getX() + half;
        double minZ = location.getZ() - half, maxZ = location.getZ() + half;
        double feet = location.getY(), head = feet + dimensions.height;
        if (feet < world.getMinHeight() || head > world.getMaxHeight()) return false;
        var border = world.getWorldBorder();
        var center = border.getCenter();
        double radius = border.getSize() / 2;
        if (minX < center.getX() - radius || maxX > center.getX() + radius
                || minZ < center.getZ() - radius || maxZ > center.getZ() + radius) return false;
        boolean supported = false;
        // Include two blocks below the feet: fences/walls may extend 1.5 blocks high.
        int bottom = Math.max(world.getMinHeight(), (int) Math.floor(feet) - 2);
        int top = Math.min(world.getMaxHeight() - 1, (int) Math.floor(head - EPSILON));
        for (int x = (int) Math.floor(minX) - 1; x <= (int) Math.floor(maxX - EPSILON) + 1; x++) {
            for (int z = (int) Math.floor(minZ) - 1; z <= (int) Math.floor(maxZ - EPSILON) + 1; z++) {
                for (int y = bottom; y <= top; y++) {
                    Block block = world.getBlockAt(x, y, z);
                    boolean hazard = HAZARDS.contains(block.getType());
                    boolean fluid = block.isLiquid() || block.getBlockData() instanceof Waterlogged water && water.isWaterlogged();
                    if ((hazard || fluid) && overlap(minX, maxX, x, x + 1) && overlap(minZ, maxZ, z, z + 1)
                            && y + 1 > feet + EPSILON && y < head - EPSILON) return false;
                    // Bukkit collision boxes are BLOCK-LOCAL, unlike Block#getBoundingBox.
                    for (BoundingBox box : block.getCollisionShape().getBoundingBoxes()) {
                        if (box.getVolume() <= 0) continue;
                        if (!overlap(minX, maxX, x + box.getMinX(), x + box.getMaxX())
                                || !overlap(minZ, maxZ, z + box.getMinZ(), z + box.getMaxZ())) continue;
                        double surface = y + box.getMaxY();
                        if (overlap(feet, head, y + box.getMinY(), surface)) return false;
                        if (Math.abs(surface - feet) <= EPSILON) {
                            if (hazard) return false;
                            supported = true;
                        }
                    }
                }
            }
        }
        return supported;
    }

    /** Candidate heights for one home-recovery column; exact destination is always tried first. */
    public List<Location> heights(Location column, Dimensions dimensions, int verticalRadius, ChunkAccess access) {
        if (!readable(column, dimensions, access)) return List.of();
        int radius = Math.max(0, Math.min(4, verticalRadius));
        var heights = new TreeSet<Double>(Comparator.comparingDouble((Double y) -> Math.abs(y - column.getY())).thenComparingDouble(y -> y));
        heights.add(column.getY());
        var world = column.getWorld();
        int minimum = Math.max(world.getMinHeight(), (int) Math.floor(column.getY() - radius) - 2);
        int maximum = Math.min(world.getMaxHeight() - 1, (int) Math.floor(column.getY() + radius));
        for (int y = minimum; y <= maximum; y++) {
            Block block = world.getBlockAt(column.getBlockX(), y, column.getBlockZ());
            for (BoundingBox box : block.getCollisionShape().getBoundingBoxes()) {
                double surface = y + box.getMaxY();
                if (Math.abs(surface - column.getY()) <= radius + EPSILON) heights.add(surface);
            }
        }
        return heights.stream().limit(16).map(y -> new Location(world, column.getX(), y, column.getZ(), column.getYaw(), column.getPitch())).toList();
    }

    /** RTP examines actual support surfaces, not every possible whole-number feet position.
     * Call on the owning region after readable(); safe() still checks the entire body. */
    public List<Location> supportSurfaces(Location column, int blockY, Dimensions dimensions, ChunkAccess access) {
        if (!readable(column, dimensions, access) || blockY < column.getWorld().getMinHeight()
                || blockY >= column.getWorld().getMaxHeight()) return List.of();
        final var block = column.getWorld().getBlockAt(column.getBlockX(), blockY, column.getBlockZ());
        if (HAZARDS.contains(block.getType()) || block.isLiquid()) return List.of();
        final var surfaces = new TreeSet<Double>(Comparator.reverseOrder());
        double half = dimensions.width / 2;
        double localX = column.getX() - column.getBlockX(), localZ = column.getZ() - column.getBlockZ();
        for (BoundingBox box : block.getCollisionShape().getBoundingBoxes()) {
            if (box.getVolume() > 0 && overlap(localX - half, localX + half, box.getMinX(), box.getMaxX())
                    && overlap(localZ - half, localZ + half, box.getMinZ(), box.getMaxZ())) {
                surfaces.add(blockY + box.getMaxY());
            }
        }
        return surfaces.stream().limit(16).map(y -> new Location(column.getWorld(), column.getX(), y,
                column.getZ(), column.getYaw(), column.getPitch())).toList();
    }

    private static boolean overlap(double aMin, double aMax, double bMin, double bMax) {
        return aMax > bMin + EPSILON && aMin < bMax - EPSILON;
    }
    private static boolean finite(Location location) {
        return location != null && Double.isFinite(location.getX()) && Double.isFinite(location.getY())
                && Double.isFinite(location.getZ()) && Math.abs(location.getX()) <= 30_000_000
                && Math.abs(location.getZ()) <= 30_000_000 && Math.abs(location.getY()) <= 30_000_000;
    }
}
