package com.dravorax.essentialsdx.api.model;

import java.util.Objects;
import java.util.Optional;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;

/** A serializable destination that can also describe a future remote region. */
public record StoredLocation(
        String world,
        double x,
        double y,
        double z,
        float yaw,
        float pitch,
        String region,
        String server
) {
    public StoredLocation {
        world = requireText(world, "world");
        requireFinite(x, "x");
        requireFinite(y, "y");
        requireFinite(z, "z");
        requireFinite(yaw, "yaw");
        requireFinite(pitch, "pitch");
        region = normalizeNullable(region);
        server = normalizeNullable(server);
    }

    public static StoredLocation from(final Location location, final String region, final String server) {
        Objects.requireNonNull(location, "location");
        final World locationWorld = Objects.requireNonNull(location.getWorld(), "location world");
        return new StoredLocation(
                locationWorld.getName(),
                location.getX(),
                location.getY(),
                location.getZ(),
                location.getYaw(),
                location.getPitch(),
                region,
                server
        );
    }

    public Optional<Location> resolveLocal(final Server bukkitServer) {
        Objects.requireNonNull(bukkitServer, "bukkitServer");
        final World resolvedWorld = bukkitServer.getWorld(world);
        return resolvedWorld == null
                ? Optional.empty()
                : Optional.of(new Location(resolvedWorld, x, y, z, yaw, pitch));
    }

    private static String requireText(final String value, final String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " cannot be blank");
        }
        return value;
    }

    private static String normalizeNullable(final String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static void requireFinite(final double value, final String name) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite");
        }
    }

    private static void requireFinite(final float value, final String name) {
        if (!Float.isFinite(value)) {
            throw new IllegalArgumentException(name + " must be finite");
        }
    }
}

