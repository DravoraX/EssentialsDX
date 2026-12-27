package com.dravorax.essentialsdx.storage;

import com.dravorax.essentialsdx.diagnostics.OperationMetrics;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/** Strict reads, forced writes, one verified previous snapshot. Never substitutes empty data after a parse failure. */
public final class AtomicYamlStore {
    private AtomicYamlStore() { }
    public static YamlConfiguration load(Path file) {
        var yaml = new YamlConfiguration();
        try {
            requireUnambiguousTarget(file);
            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(file))
                throw new IOException("Storage target is not a regular file: " + file);
            if (Files.isRegularFile(file)) yaml.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
            return yaml;
        } catch (IOException | InvalidConfigurationException failure) {
            throw new IllegalStateException("Cannot safely load " + file + ". Original data preserved; inspect .bak before recovery.", failure);
        }
    }
    public static void write(Path file, String yaml, String metric) throws IOException {
        final OperationMetrics operation = OperationMetrics.named(metric);
        final long start = System.nanoTime();
        boolean success = false;
        try {
            // Reject bad replacements before touching either the current snapshot or its backup.
            validate(yaml, "Replacement YAML is invalid for " + file);
            requireUnambiguousTarget(file);
            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(file))
                throw new IOException("Storage target is not a regular file: " + file);
            Files.createDirectories(file.getParent());
            // Verify the old file before preserving it as the recovery snapshot.
            if (Files.isRegularFile(file)) {
                byte[] previous = Files.readAllBytes(file);
                validate(new String(previous, StandardCharsets.UTF_8),
                        "Existing YAML is corrupt; refused to overwrite " + file);
                replace(file.resolveSibling(file.getFileName() + ".bak"), previous);
                if (!java.util.Arrays.equals(previous, Files.readAllBytes(file.resolveSibling(file.getFileName() + ".bak"))))
                    throw new IOException("Backup verification failed for " + file);
            }
            replace(file, yaml.getBytes(StandardCharsets.UTF_8));
            success = true;
        } finally {
            operation.record(System.nanoTime() - start, success);
        }
    }
    private static void validate(String yaml, String message) throws IOException {
        try { new YamlConfiguration().loadFromString(yaml); }
        catch (InvalidConfigurationException invalid) { throw new IOException(message, invalid); }
    }
    private static void requireUnambiguousTarget(Path file) throws IOException {
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)
                && Files.exists(file.resolveSibling(file.getFileName() + ".bak"), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Primary storage is missing but a recovery backup exists: " + file
                    + ". Restore a reviewed backup before starting; refused to initialize empty data.");
    }
    private static void replace(Path target, byte[] bytes) throws IOException {
        Path temporary = Files.createTempFile(target.getParent(), ".edx-data-", ".tmp");
        try {
            try (FileChannel output = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) output.write(buffer);
                output.force(true);
            }
            // A failed save is recoverable; a torn replacement must never be reported as success.
            // Do not silently weaken this contract on network/unsupported filesystems.
            moveWithRetry(temporary, target);
        } finally { Files.deleteIfExists(temporary); }
    }

    static void moveWithRetry(Path temporary, Path target) throws IOException {
        for (int delayMillis = 25; ; delayMillis *= 2) {
            try {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                return;
            } catch (AccessDeniedException denied) {
                // A Windows sharing violation can briefly prevent atomic replacement.
                // Keep the forced temporary file and retry the same atomic move.
                if (delayMillis > 400) throw denied;
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    var failure = new InterruptedIOException("Interrupted replacing " + target);
                    failure.initCause(denied);
                    throw failure;
                }
            }
        }
    }
}
