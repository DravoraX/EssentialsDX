package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.Map;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Resolves nearby terrain on its owner. Only the regional SDK can move the player. */
final class RegionalMovementCommands {
    private static final String UTILITY = "modules/utility/config.yml";
    // The vanilla block ray tracer nudges its endpoints. Keep clearance when looking along a chunk edge.
    private static final double CHUNK_CLEARANCE = 0.001;
    private final RegionalTravel travel;
    private final PlatformScheduler scheduler;
    private final ConfigurationManager configs;
    private final MessageService messages;

    RegionalMovementCommands(RegionalTravel travel, PlatformScheduler scheduler, ConfigurationManager configs,
                             MessageService messages) {
        this.travel = travel;
        this.scheduler = scheduler;
        this.configs = configs;
        this.messages = messages;
    }

    boolean command(String name, CommandContext context) {
        if (context.arguments().length != 0) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/" + name));
            return true;
        }
        context.player().ifPresent(player -> scheduler.runEntity(player, () -> {
            if (name.equals("back")) {
                travel.back(player);
                return;
            }
            if (!travel.canMove(player, name)) return;
            Location at = player.getLocation();
            Location target = name.equals("top") ? top(at) : jump(player, at);
            if (target == null) {
                messages.send(player, name.equals("top") ? "error.unsafe-location" : "utility.jump-no-target");
                return;
            }
            travel.moveLocal(player, name, target);
        }, () -> { }));
        return true;
    }

    private Location top(Location at) {
        World world = at.getWorld();
        int x = at.getBlockX();
        int z = at.getBlockZ();
        if (world == null || !readable(world, x >> 4, z >> 4)) return null;
        int y = world.getHighestBlockYAt(x, z) + 1;
        int maximumRise = Math.max(1, Math.min(4096, configs.file(UTILITY).getInt("top-search-height", 256)));
        if (y <= world.getMinHeight() || y + 1 >= world.getMaxHeight() || y <= at.getBlockY() || y - at.getBlockY() > maximumRise) return null;
        return new Location(world, x + 0.5, y, z + 0.5, at.getYaw(), at.getPitch());
    }

    private Location jump(Player player, Location at) {
        Location eye = player.getEyeLocation();
        World world = eye.getWorld();
        if (world == null || !world.equals(at.getWorld())) return null;
        Vector direction = eye.getDirection();
        int distance = Math.max(1, Math.min(128, configs.file(UTILITY).getInt("jump-distance", 12)));
        double readableDistance = readableRayLength(eye, direction, distance, (x, z) -> readable(world, x, z));
        if (readableDistance <= 0) return null;
        var hit = world.rayTraceBlocks(eye, direction, readableDistance, FluidCollisionMode.NEVER, false);
        if (hit == null || hit.getHitBlock() == null) return null;
        var block = hit.getHitBlock();
        int y = block.getY() + 1;
        if (y <= world.getMinHeight() || y + 1 >= world.getMaxHeight()) return null;
        return new Location(world, block.getX() + 0.5, y, block.getZ() + 0.5, at.getYaw(), at.getPitch());
    }

    private boolean readable(World world, int x, int z) {
        return scheduler.ownsChunk(world, x, z) && world.isChunkLoaded(x, z);
    }

    @FunctionalInterface
    interface ChunkAccess { boolean readable(int x, int z); }

    /** Truncates the ray before any unreadable chunk, including corner and negative-coordinate intersections. */
    static double readableRayLength(Location start, Vector direction, double length, ChunkAccess access) {
        double x = start.getX();
        double z = start.getZ();
        double endX = x + direction.getX() * length;
        double endZ = z + direction.getZ() * length;
        int minX = chunk(Math.min(x, endX) - CHUNK_CLEARANCE);
        int minZ = chunk(Math.min(z, endZ) - CHUNK_CLEARANCE);
        int maxX = chunk(Math.max(x, endX) + CHUNK_CLEARANCE);
        int maxZ = chunk(Math.max(z, endZ) + CHUNK_CLEARANCE);
        double readable = length;
        for (int cx = minX; cx <= maxX; cx++) {
            var xRange = intersection(x, direction.getX(), cx);
            for (int cz = minZ; cz <= maxZ; cz++) {
                var zRange = intersection(z, direction.getZ(), cz);
                double enter = Math.max(0, Math.max(xRange.near(), zRange.near()));
                double exit = Math.min(xRange.far(), zRange.far());
                if (enter <= exit && enter <= readable && !access.readable(cx, cz)) {
                    readable = Math.max(0, enter - CHUNK_CLEARANCE);
                    if (readable == 0) return 0;
                }
            }
        }
        return readable;
    }

    private static int chunk(double position) { return (int) Math.floor(position) >> 4; }

    private record RayRange(double near, double far) { }

    private static RayRange intersection(double position, double direction, int chunk) {
        double minimum = chunk * 16.0 - CHUNK_CLEARANCE;
        double maximum = (chunk + 1) * 16.0 + CHUNK_CLEARANCE;
        if (direction == 0) {
            return position < minimum || position > maximum
                    ? new RayRange(Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)
                    : new RayRange(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY);
        }
        double first = (minimum - position) / direction;
        double second = (maximum - position) / direction;
        return new RayRange(Math.min(first, second), Math.max(first, second));
    }
}
