package com.dravorax.essentialsdx.migration;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.util.NamePolicy;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/** Reads the documented EssentialsX location formats without loading EssentialsX classes. */
final class EssentialsXDataReader {
    MigrationPlan read(final Path essentialsFolder) throws IOException {
        final Map<UUID, Map<String, StoredLocation>> homes = new LinkedHashMap<>();
        final Map<String, StoredLocation> warps = new LinkedHashMap<>();
        final MutableCounts counts = new MutableCounts();

        readHomes(essentialsFolder.resolve("userdata"), homes, counts);
        readWarps(essentialsFolder.resolve("warps"), warps, counts);
        final StoredLocation spawn = readSpawn(essentialsFolder.resolve("spawn.yml"), counts).orElse(null);
        return new MigrationPlan(homes, warps, spawn, counts.users, counts.skipped);
    }

    private static void readHomes(final Path folder, final Map<UUID, Map<String, StoredLocation>> homes,
                                  final MutableCounts counts) throws IOException {
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> files = Files.list(folder)) {
            for (final Path file : files.filter(EssentialsXDataReader::safeYamlFile).toList()) {
                final String fileName = file.getFileName().toString();
                final UUID owner;
                try {
                    owner = UUID.fromString(fileName.substring(0, fileName.length() - 4));
                } catch (final IllegalArgumentException exception) {
                    counts.skipped++;
                    continue;
                }
                counts.users++;
                final ConfigurationSection section = com.dravorax.essentialsdx.storage.AtomicYamlStore.load(file)
                        .getConfigurationSection("homes");
                if (section == null) {
                    continue;
                }
                final Map<String, StoredLocation> ownerHomes = new LinkedHashMap<>();
                for (final String name : section.getKeys(false)) {
                    if (!NamePolicy.validDestinationName(name)) {
                        counts.skipped++;
                        continue;
                    }
                    readLocation(section.getConfigurationSection(name)).ifPresentOrElse(
                            location -> ownerHomes.put(name, location), () -> counts.skipped++);
                }
                if (!ownerHomes.isEmpty()) {
                    homes.put(owner, ownerHomes);
                }
            }
        }
    }

    private static void readWarps(final Path folder, final Map<String, StoredLocation> warps,
                                  final MutableCounts counts) throws IOException {
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> files = Files.list(folder)) {
            for (final Path file : files.filter(EssentialsXDataReader::safeYamlFile).toList()) {
                final YamlConfiguration yaml = com.dravorax.essentialsdx.storage.AtomicYamlStore.load(file);
                final String fallback = file.getFileName().toString().replaceFirst("(?i)\\.yml$", "");
                final String name = yaml.getString("name", fallback);
                if (!NamePolicy.validDestinationName(name)) {
                    counts.skipped++;
                    continue;
                }
                readLocation(yaml).ifPresentOrElse(
                        location -> warps.put(name, location), () -> counts.skipped++);
            }
        }
    }

    private static Optional<StoredLocation> readSpawn(final Path file, final MutableCounts counts) {
        if (!safeYamlFile(file)) {
            return Optional.empty();
        }
        final ConfigurationSection spawns = com.dravorax.essentialsdx.storage.AtomicYamlStore.load(file)
                .getConfigurationSection("spawns");
        if (spawns == null || spawns.getKeys(false).isEmpty()) {
            return Optional.empty();
        }
        final String selected = spawns.isConfigurationSection("default")
                ? "default" : spawns.getKeys(false).iterator().next();
        final Optional<StoredLocation> location = readLocation(spawns.getConfigurationSection(selected));
        if (location.isEmpty()) {
            counts.skipped++;
        }
        return location;
    }

    private static Optional<StoredLocation> readLocation(final ConfigurationSection section) {
        if (section == null) {
            return Optional.empty();
        }
        final String worldName = section.getString("world-name", "").trim();
        final String worldId = section.getString("world", "").trim();
        final String world = worldName.isEmpty() ? worldId : worldName;
        if (world.isEmpty() || !(section.get("x") instanceof Number)
                || !(section.get("y") instanceof Number) || !(section.get("z") instanceof Number)
                || section.contains("yaw") && !(section.get("yaw") instanceof Number)
                || section.contains("pitch") && !(section.get("pitch") instanceof Number)) {
            return Optional.empty();
        }
        try {
            return Optional.of(new StoredLocation(
                    world,
                    section.getDouble("x"),
                    section.getDouble("y"),
                    section.getDouble("z"),
                    (float) section.getDouble("yaw"),
                    (float) section.getDouble("pitch"),
                    null,
                    null
            ));
        } catch (final IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    private static boolean safeYamlFile(final Path file) {
        return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                && file.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".yml");
    }

    record MigrationPlan(Map<UUID, Map<String, StoredLocation>> homes,
                         Map<String, StoredLocation> warps,
                         StoredLocation spawn,
                         int users,
                         int skipped) {
        int homeCount() {
            return homes.values().stream().mapToInt(Map::size).sum();
        }
    }

    private static final class MutableCounts {
        private int users;
        private int skipped;
    }
}
