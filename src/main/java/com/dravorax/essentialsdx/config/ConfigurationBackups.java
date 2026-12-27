package com.dravorax.essentialsdx.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** Last-good snapshots, verified byte-for-byte before any configuration is applied. */
final class ConfigurationBackups {
    private ConfigurationBackups() { }

    static Path create(final Path root, final Map<String, String> files) throws IOException {
        final Path directory = root.resolve("backups/configuration").toAbsolutePath().normalize();
        Files.createDirectories(directory);
        final Path backup = directory.resolve("config-" + System.currentTimeMillis() + "-" + UUID.randomUUID() + ".zip");
        try (var zip = new ZipOutputStream(Files.newOutputStream(backup))) {
            for (var entry : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        try (var zip = new ZipFile(backup.toFile(), StandardCharsets.UTF_8)) {
            for (var entry : files.entrySet()) {
                var stored = zip.getEntry(entry.getKey());
                if (stored == null || !new String(zip.getInputStream(stored).readAllBytes(), StandardCharsets.UTF_8)
                        .equals(entry.getValue())) {
                    throw new IOException("Configuration backup verification failed: " + backup.getFileName());
                }
            }
        }
        // Retain only our own generated snapshots; never traverse other backup directories.
        try (var paths = Files.list(directory)) {
            for (Path old : paths.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().matches("config-[0-9]+-[0-9a-f-]{36}\\.zip"))
                    .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed())
                    .skip(10).toList()) {
                if (old.toAbsolutePath().normalize().getParent().equals(directory)) Files.delete(old);
            }
        }
        return backup;
    }
}
