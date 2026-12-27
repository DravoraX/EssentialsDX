package com.dravorax.essentialsdx.migration;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.migration.EssentialsXDataReader.MigrationPlan;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.storage.LocationRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/** Preview-first, non-destructive EssentialsX location migration. */
public final class EssentialsXMigrationService {
    private final JavaPlugin plugin;
    private final PlatformScheduler scheduler;
    private final LocationRepository repository;
    private final String storageFile;
    private final AtomicBoolean running = new AtomicBoolean();

    public EssentialsXMigrationService(final JavaPlugin plugin, final PlatformScheduler scheduler,
                                       final LocationRepository repository, final String storageFile) {
        this.plugin = plugin;
        this.scheduler = scheduler;
        this.repository = repository;
        this.storageFile = storageFile;
    }

    public CompletionStage<Result> run(final boolean apply) {
        if (!running.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(Result.alreadyRunning());
        }
        final CompletableFuture<Result> future = new CompletableFuture<>();
        scheduler.runAsync(() -> {
            try {
                future.complete(migrate(apply));
            } catch (final IOException | RuntimeException exception) {
                future.complete(new Result(false, false, 0, 0, 0, false, 0, null,
                        exception.getClass().getSimpleName() + ": " + exception.getMessage()));
            } finally {
                running.set(false);
            }
        }, () -> {
            running.set(false);
            future.complete(new Result(false, false, 0, 0, 0, false, 0, null,
                    "Migration did not start because the plugin is shutting down. No source data was changed."));
        });
        return future;
    }

    private Result migrate(final boolean apply) throws IOException {
        final Path pluginsFolder = requirePluginsFolder();
        final Path source = pluginsFolder.resolve("Essentials").normalize();
        if (!source.startsWith(pluginsFolder) || !Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) {
            return Result.missingSource();
        }
        final MigrationPlan plan = new EssentialsXDataReader().read(source);
        if (!apply) {
            return Result.preview(plan);
        }

        final Path backup = createBackup(plan);
        var imported = repository.importMissing(plan.homes(), plan.warps(), plan.spawn());
        int importedHomes = imported.homes(), importedWarps = imported.warps();
        boolean importedSpawn = imported.spawn();
        repository.flushOrThrow();
        writeReport(backup, source, plan, importedHomes, importedWarps, importedSpawn);
        return new Result(true, false, plan.users(), importedHomes, importedWarps, importedSpawn,
                plan.skipped(), backup.toString(), null);
    }

    private Path createBackup(final MigrationPlan plan) throws IOException {
        final Path dataFolder = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
        final Path configuredStorage = dataFolder.resolve(storageFile).normalize();
        if (!configuredStorage.startsWith(dataFolder)) {
            throw new IOException("Configured storage path leaves the EssentialsDX directory");
        }
        final String stamp = Instant.now().toString().replace(':', '-');
        final Path backup = dataFolder.resolve("migration-backups").resolve(stamp).normalize();
        if (!backup.startsWith(dataFolder)) {
            throw new IOException("Backup path leaves the EssentialsDX directory");
        }
        Files.createDirectories(backup);
        repository.flushOrThrow();
        if (Files.isRegularFile(configuredStorage, LinkOption.NOFOLLOW_LINKS)) {
            Files.copy(configuredStorage, backup.resolve("locations-before.yml"),
                    StandardCopyOption.COPY_ATTRIBUTES);
            com.dravorax.essentialsdx.storage.AtomicYamlStore.load(backup.resolve("locations-before.yml"));
        }
        return backup;
    }

    private static void writeReport(final Path backup, final Path source, final MigrationPlan plan,
                                    final int homes, final int warps, final boolean spawn) throws IOException {
        final YamlConfiguration report = new YamlConfiguration();
        report.set("source", source.toString());
        report.set("source-modified", false);
        report.set("existing-essentialsdx-values-overwritten", false);
        report.set("scanned-users", plan.users());
        report.set("imported-homes", homes);
        report.set("imported-warps", warps);
        report.set("imported-spawn", spawn);
        report.set("skipped-records", plan.skipped());
        report.save(backup.resolve("migration-report.yml").toFile());
    }

    private Path requirePluginsFolder() throws IOException {
        final Path dataFolder = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
        final Path parent = dataFolder.getParent();
        if (parent == null) {
            throw new IOException("EssentialsDX has no plugins directory parent");
        }
        return parent;
    }

    public record Result(boolean applied, boolean busy, int users, int homes, int warps, boolean spawn,
                         int skipped, String backup, String error) {
        private static Result preview(final MigrationPlan plan) {
            return new Result(false, false, plan.users(), plan.homeCount(), plan.warps().size(),
                    plan.spawn() != null, plan.skipped(), null, null);
        }

        private static Result alreadyRunning() {
            return new Result(false, true, 0, 0, 0, false, 0, null, null);
        }

        private static Result missingSource() {
            return new Result(false, false, 0, 0, 0, false, 0, null,
                    "plugins/Essentials was not found");
        }
    }
}
