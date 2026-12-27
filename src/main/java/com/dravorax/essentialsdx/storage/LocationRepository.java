package com.dravorax.essentialsdx.storage;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.util.NamePolicy;
import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.logging.Level;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/** Thread-safe runtime cache with coalesced, atomic snapshot persistence. */
public final class LocationRepository implements AutoCloseable {
    private final JavaPlugin plugin;
    private final PlatformScheduler scheduler;
    private final Path file;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private final Map<UUID, Map<String, HomeEntry>> homes = new LinkedHashMap<>();
    private final Map<String, StoredLocation> warps = new LinkedHashMap<>();
    private final java.util.Set<Runnable> warpListeners = new java.util.concurrent.CopyOnWriteArraySet<>();
    public Runnable onWarpsChanged(Runnable listener) { warpListeners.add(listener); return () -> warpListeners.remove(listener); }
    private void warpsChanged() {
        for (Runnable listener : warpListeners) try { listener.run(); }
        catch (RuntimeException failure) { plugin.getLogger().warning("Warp saved; a menu refresh needs reopening: " + failure.getClass().getSimpleName()); }
    }
    private final AtomicBoolean dirty = new AtomicBoolean();
    private final AtomicBoolean saving = new AtomicBoolean();
    private StoredLocation spawn;
    private StoredLocation firstSpawn;
    private boolean loadedSuccessfully;
    private volatile boolean recoveryPaused;
    private boolean setupInProgress;
    private boolean locationSaveInProgress;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final com.dravorax.essentialsdx.diagnostics.OperationMetrics metrics = com.dravorax.essentialsdx.diagnostics.OperationMetrics.named("locations-save");

    public LocationRepository(final JavaPlugin plugin, final PlatformScheduler scheduler, final String relativePath) {
        this.plugin = plugin;
        this.scheduler = scheduler;
        this.file = plugin.getDataFolder().toPath().resolve(relativePath).normalize();
        if (!file.startsWith(plugin.getDataFolder().toPath().normalize())) {
            throw new IllegalArgumentException("Storage path leaves the plugin directory: " + relativePath);
        }
    }

    public void load() {
        boolean changedWarps = false;
        lock.writeLock().lock();
        try {
            ensureWritable();
            loadedSuccessfully = false;
            final YamlConfiguration yaml = AtomicYamlStore.load(file);
            if (yaml.contains("schema-version") && (!yaml.isInt("schema-version") || yaml.getInt("schema-version") != 1))
                throw new IllegalStateException("Unsupported location schema in " + file);
            final Map<UUID, Map<String, HomeEntry>> loadedHomes = new LinkedHashMap<>();
            final Map<String, StoredLocation> loadedWarps = new LinkedHashMap<>();
            final ConfigurationSection homesSection = section(yaml, "homes");
            if (homesSection != null) {
                for (final String uuidText : homesSection.getKeys(false)) {
                    try {
                        final UUID uuid = UUID.fromString(uuidText);
                        final ConfigurationSection ownerSection = section(homesSection, uuidText);
                        if (ownerSection == null) throw new IllegalArgumentException("Missing owner section");
                        final Map<String, HomeEntry> ownerHomes = new LinkedHashMap<>();
                        for (final String name : ownerSection.getKeys(false)) {
                            if (!NamePolicy.validDestinationName(name)) throw new IllegalArgumentException("Invalid home name: " + name);
                            final ConfigurationSection home = section(ownerSection, name);
                            final StoredLocation location = read(home).orElseThrow();
                            final Object rawIcon = home.get("icon");
                            final String icon = rawIcon instanceof String value && validIconName(value) ? value : null;
                            if (ownerHomes.putIfAbsent(normalize(name), new HomeEntry(location, icon)) != null)
                                throw new IllegalArgumentException("Duplicate normalized home name: " + name);
                        }
                        if (!ownerHomes.isEmpty()) {
                            if (loadedHomes.putIfAbsent(uuid, ownerHomes) != null)
                                throw new IllegalArgumentException("Duplicate owner UUID");
                        }
                    } catch (final IllegalArgumentException exception) {
                        throw new IllegalStateException("Malformed homes for " + uuidText + " in " + file + "; original data preserved", exception);
                    }
                }
            }
            final ConfigurationSection warpsSection = section(yaml, "warps");
            if (warpsSection != null) {
                for (final String name : warpsSection.getKeys(false)) {
                    if (!NamePolicy.validDestinationName(name)) throw new IllegalStateException("Invalid warp name " + name + " in " + file);
                    final StoredLocation location = read(section(warpsSection, name)).orElseThrow();
                    if (loadedWarps.putIfAbsent(normalize(name), location) != null)
                        throw new IllegalStateException("Duplicate normalized warp name " + name + " in " + file);
                }
            }
            final StoredLocation loadedSpawn = read(section(yaml, "spawn")).orElse(null);
            final StoredLocation loadedFirst = read(section(yaml, "first-spawn")).orElse(null);
            changedWarps = !warps.equals(loadedWarps)
                    || !java.util.List.copyOf(warps.keySet()).equals(java.util.List.copyOf(loadedWarps.keySet()));
            homes.clear(); homes.putAll(loadedHomes);
            warps.clear(); warps.putAll(loadedWarps);
            spawn = loadedSpawn;
            firstSpawn = loadedFirst;
            loadedSuccessfully = true;
        } finally {
            lock.writeLock().unlock();
        }
        // Observers may read the committed library or schedule player-owner work.
        // Never notify from inside the repository lock or after a failed load.
        if (changedWarps) warpsChanged();
    }

    public void putHome(final UUID owner, final String name, final StoredLocation location) {
        blockingChange(proposed -> { proposed.homes.computeIfAbsent(owner, ignored -> new LinkedHashMap<>())
                .compute(normalize(name), (key, previous) -> updateLocation(previous, location)); return null; });
    }

    /** Migration must not overwrite a home created after its initial source scan. */
    public boolean putHomeIfAbsent(final UUID owner, final String name, final StoredLocation location) {
        return blockingChange(proposed -> proposed.homes.computeIfAbsent(owner, ignored -> new LinkedHashMap<>())
                .putIfAbsent(normalize(name), new HomeEntry(location, null)) == null);
    }

    public boolean removeHome(final UUID owner, final String name) {
        return blockingChange(proposed -> {
            var entries = proposed.homes.get(owner);
            boolean removed = entries != null && entries.remove(normalize(name)) != null;
            if (entries != null && entries.isEmpty()) proposed.homes.remove(owner);
            return removed;
        });
    }

    /** Reviewed GUI changes are compare-and-set operations, never delete-then-create. */
    public boolean renameHome(final UUID owner, final String name, final String replacement,
                              final StoredLocation expected) {
        if (!NamePolicy.validDestinationName(name) || !NamePolicy.validDestinationName(replacement)) return false;
        return blockingChange(proposed -> {
            final Map<String, HomeEntry> entries = proposed.homes.get(owner);
            if (expected == null || entries == null || !matches(entries.get(normalize(name)), expected)
                    || entries.containsKey(normalize(replacement))) return false;
            final Map<String, HomeEntry> renamed = new LinkedHashMap<>();
            entries.forEach((key, value) -> renamed.put(key.equals(normalize(name)) ? normalize(replacement) : key, value));
            proposed.homes.put(owner, renamed);
            return true;
        });
    }

    public boolean removeReviewedHome(final UUID owner, final String name, final StoredLocation expected) {
        return blockingChange(proposed -> {
            final Map<String, HomeEntry> entries = proposed.homes.get(owner);
            if (expected == null || entries == null || !matches(entries.get(normalize(name)), expected)) return false;
            entries.remove(normalize(name));
            if (entries.isEmpty()) proposed.homes.remove(owner);
            return true;
        });
    }

    /** Limit and name uniqueness are checked under the same lock as insertion. */
    public boolean createReviewedHome(final UUID owner, final String name, final StoredLocation location, final int limit) {
        if (!NamePolicy.validDestinationName(name) || location == null) return false;
        return blockingChange(proposed -> {
            final Map<String, HomeEntry> entries = proposed.homes.getOrDefault(owner, Map.of());
            if (entries.size() >= limit || entries.containsKey(normalize(name))) return false;
            proposed.homes.computeIfAbsent(owner, ignored -> new LinkedHashMap<>()).put(normalize(name), new HomeEntry(location, null));
            return true;
        });
    }

    public Optional<StoredLocation> home(final UUID owner, final String name) {
        return homeEntry(owner, name).map(HomeEntry::location);
    }

    /** Immutable review snapshot; its identity distinguishes a rewritten or recreated home. */
    public record HomeEntry(StoredLocation location, String icon) {
        public HomeEntry { Objects.requireNonNull(location, "location"); }
    }

    public Optional<HomeEntry> homeEntry(final UUID owner, final String name) {
        lock.readLock().lock();
        try {
            return Optional.ofNullable(homes.getOrDefault(owner, Map.of()).get(normalize(name)));
        } finally {
            lock.readLock().unlock();
        }
    }

    public enum HomeChange { CREATED, UPDATED, REMOVED, RENAMED, CONFLICT, LIMIT_REACHED, INVALID_NAME }

    /** A null icon clears the override. Save and publish it with the reviewed home. */
    public java.util.concurrent.CompletableFuture<HomeChange> setHomeIconDurably(
            UUID owner, String name, HomeEntry expected, String icon) {
        Objects.requireNonNull(owner, "owner");
        if (!NamePolicy.validDestinationName(name)) return java.util.concurrent.CompletableFuture.completedFuture(HomeChange.INVALID_NAME);
        if (icon != null && !validIconName(icon)) throw new IllegalArgumentException("Invalid home icon material");
        final Map<String, HomeEntry> proposedOwner;
        lock.writeLock().lock();
        try {
            ensureWritable();
            String key = normalize(name);
            Map<String, HomeEntry> entries = homes.getOrDefault(owner, Map.of());
            HomeEntry current = entries.get(key);
            if (current == null || current != expected)
                return java.util.concurrent.CompletableFuture.completedFuture(HomeChange.CONFLICT);
            if (Objects.equals(current.icon(), icon))
                return java.util.concurrent.CompletableFuture.completedFuture(HomeChange.UPDATED);
            proposedOwner = new LinkedHashMap<>(entries);
            proposedOwner.put(key, new HomeEntry(current.location(), icon));
            admitLocationChange();
        } finally { lock.writeLock().unlock(); }
        return persistHomeEntries(owner, proposedOwner, HomeChange.UPDATED);
    }

    /** Permission/world checks belong on the caller's entity thread, before admission. */
    public java.util.concurrent.CompletableFuture<HomeChange> setHomeDurably(
            UUID owner, String name, StoredLocation location, int limit, boolean createOnly) {
        return changeHomeDurably(owner, name, null, location, null, limit, createOnly ? "create" : "set");
    }

    public java.util.concurrent.CompletableFuture<HomeChange> removeHomeDurably(
            UUID owner, String name, StoredLocation expected) {
        return changeHomeDurably(owner, name, null, null, expected, 0, "remove");
    }

    public java.util.concurrent.CompletableFuture<HomeChange> renameHomeDurably(
            UUID owner, String name, String replacement, StoredLocation expected) {
        return changeHomeDurably(owner, name, replacement, null, expected, 0, "rename");
    }

    /**
     * Stage without publishing, force an atomic single-file replacement on a worker, then publish/acknowledge.
     * One admitted location transaction bounds memory; competing writes receive a retryable busy error.
     * Reads continue to see the last committed home throughout disk I/O. Disconnects do not cancel an
     * admitted write. Legacy primitive repository mutations are durable and worker-only.
     */
    private java.util.concurrent.CompletableFuture<HomeChange> changeHomeDurably(
            UUID owner, String name, String replacement, StoredLocation location, StoredLocation expected,
            int limit, String operation) {
        java.util.Objects.requireNonNull(owner, "owner");
        if (!NamePolicy.validDestinationName(name)
                || (operation.equals("rename") && !NamePolicy.validDestinationName(replacement)))
            return java.util.concurrent.CompletableFuture.completedFuture(HomeChange.INVALID_NAME);
        final Map<String, HomeEntry> proposedOwner;
        final HomeChange result;
        lock.writeLock().lock();
        try {
            ensureWritable();
            if (!loadedSuccessfully) throw new StorageUnavailableException("Location data was not loaded safely.");
            // Only this owner's entries are copied on the calling region. The full
            // server snapshot is copied/serialized by the worker, never the player tick.
            proposedOwner = new LinkedHashMap<>(homes.getOrDefault(owner, Map.of()));
            Map<String, HomeEntry> entries = proposedOwner;
            String key = normalize(name);
            HomeEntry current = entries.get(key);
            if (operation.equals("set") || operation.equals("create")) {
                java.util.Objects.requireNonNull(location, "location");
                if (current != null && operation.equals("create"))
                    return java.util.concurrent.CompletableFuture.completedFuture(HomeChange.CONFLICT);
                if (current == null && entries.size() >= limit)
                    return java.util.concurrent.CompletableFuture.completedFuture(HomeChange.LIMIT_REACHED);
                entries.put(key, updateLocation(current, location));
                result = current == null ? HomeChange.CREATED : HomeChange.UPDATED;
            } else {
                if (expected == null || !matches(current, expected)
                        || (operation.equals("rename") && entries.containsKey(normalize(replacement))))
                    return java.util.concurrent.CompletableFuture.completedFuture(HomeChange.CONFLICT);
                if (operation.equals("rename")) {
                    Map<String, HomeEntry> renamed = new LinkedHashMap<>();
                    entries.forEach((entry, value) -> renamed.put(entry.equals(key) ? normalize(replacement) : entry, value));
                    entries.clear(); entries.putAll(renamed);
                    result = HomeChange.RENAMED;
                } else {
                    entries.remove(key);
                    result = HomeChange.REMOVED;
                }
            }
            locationSaveInProgress = true;
        } finally { lock.writeLock().unlock(); }
        return persistHomeEntries(owner, proposedOwner, result);
    }

    private java.util.concurrent.CompletableFuture<HomeChange> persistHomeEntries(
            UUID owner, Map<String, HomeEntry> proposedOwner, HomeChange result) {
        return persistAdmittedChange(result, proposed -> {
            if (proposedOwner.isEmpty()) proposed.homes.remove(owner);
            else proposed.homes.put(owner, proposedOwner);
            return proposed;
        }, () -> {
            if (proposedOwner.isEmpty()) homes.remove(owner);
            else homes.put(owner, proposedOwner);
        });
    }

    public enum DestinationChange { CREATED, UPDATED, REMOVED, CONFLICT, INVALID_NAME }

    /** Caller captures the location and authorizes the action on its owning thread. */
    public java.util.concurrent.CompletableFuture<DestinationChange> setWarpDurably(
            String name, StoredLocation location) {
        java.util.Objects.requireNonNull(location, "location");
        if (!NamePolicy.validDestinationName(name))
            return java.util.concurrent.CompletableFuture.completedFuture(DestinationChange.INVALID_NAME);
        String key = normalize(name);
        final DestinationChange result;
        lock.writeLock().lock();
        try {
            admitLocationChange();
            result = warps.containsKey(key) ? DestinationChange.UPDATED : DestinationChange.CREATED;
        } finally { lock.writeLock().unlock(); }
        return persistAdmittedChange(result, proposed -> {
            proposed.warps.put(key, location); return proposed;
        }, () -> warps.put(key, location)).whenComplete((change,failure)->{if(failure==null)warpsChanged();});
    }

    /** Deletes only the destination the caller reviewed, never a replacement. */
    public java.util.concurrent.CompletableFuture<DestinationChange> removeWarpDurably(
            String name, StoredLocation expected) {
        if (!NamePolicy.validDestinationName(name))
            return java.util.concurrent.CompletableFuture.completedFuture(DestinationChange.INVALID_NAME);
        String key = normalize(name);
        lock.writeLock().lock();
        try {
            ensureWritable();
            if (expected == null || !expected.equals(warps.get(key)))
                return java.util.concurrent.CompletableFuture.completedFuture(DestinationChange.CONFLICT);
            admitLocationChange();
        } finally { lock.writeLock().unlock(); }
        return persistAdmittedChange(DestinationChange.REMOVED, proposed -> {
            proposed.warps.remove(key); return proposed;
        }, () -> warps.remove(key)).whenComplete((change,failure)->{if(failure==null)warpsChanged();});
    }

    public java.util.concurrent.CompletableFuture<DestinationChange> setSpawnDurably(
            StoredLocation location, boolean firstJoin) {
        java.util.Objects.requireNonNull(location, "location");
        final DestinationChange result;
        lock.writeLock().lock();
        try {
            admitLocationChange();
            result = (firstJoin ? firstSpawn : spawn) == null ? DestinationChange.CREATED : DestinationChange.UPDATED;
        } finally { lock.writeLock().unlock(); }
        return persistAdmittedChange(result, proposed -> new Snapshot(proposed.homes, proposed.warps,
                firstJoin ? proposed.spawn : location, firstJoin ? location : proposed.firstSpawn), () -> {
            if (firstJoin) firstSpawn = location; else spawn = location;
        });
    }

    /** Must hold the cache write lock. No disk work or full-cache copying here. */
    private void admitLocationChange() {
        ensureWritable();
        if (!loadedSuccessfully) throw new StorageUnavailableException("Location data was not loaded safely.");
        locationSaveInProgress = true;
    }

    /** Shared commit path for admitted home, warp and spawn changes. */
    private <T> java.util.concurrent.CompletableFuture<T> persistAdmittedChange(T result,
            java.util.function.UnaryOperator<Snapshot> stage, Runnable publish) {
        final var completion = new java.util.concurrent.CompletableFuture<T>();
        metrics.queue();
        Runnable rejected = () -> {
            lock.writeLock().lock();
            try { locationSaveInProgress = false; }
            finally { lock.writeLock().unlock(); }
            metrics.dequeue();
            completion.completeExceptionally(new StorageUnavailableException("Location save could not start; retry after the server is ready."));
        };
        try {
            scheduler.runAsync(() -> {
                Throwable failure = null;
                synchronized (this) {
                    try {
                        if (closed.get() || recoveryPaused) throw new StorageUnavailableException("Location storage is unavailable.");
                        Snapshot proposed = stage.apply(snapshot());
                        AtomicYamlStore.write(file, serialize(proposed), "locations-save");
                        lock.writeLock().lock();
                        try { publish.run(); }
                        finally { lock.writeLock().unlock(); }
                    } catch (Exception problem) {
                        failure = problem;
                        plugin.getLogger().log(Level.SEVERE, "Location change was not confirmed; previous runtime destinations remain active", problem);
                    } finally {
                        lock.writeLock().lock();
                        try { locationSaveInProgress = false; }
                        finally { lock.writeLock().unlock(); }
                    }
                }
                metrics.dequeue();
                if (failure == null) completion.complete(result);
                else completion.completeExceptionally(failure);
            }, rejected);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // PlatformScheduler invokes rejected exactly once before propagating saturation.
        }
        return completion;
    }

    public Map<String, StoredLocation> homes(final UUID owner) {
        lock.readLock().lock();
        try {
            var locations = new LinkedHashMap<String, StoredLocation>();
            homes.getOrDefault(owner, Map.of()).forEach((name, home) -> locations.put(name, home.location()));
            return Collections.unmodifiableMap(locations);
        } finally {
            lock.readLock().unlock();
        }
    }

    public Map<String, HomeEntry> homeEntries(final UUID owner) {
        lock.readLock().lock();
        try {
            return Collections.unmodifiableMap(new LinkedHashMap<>(homes.getOrDefault(owner, Map.of())));
        } finally {
            lock.readLock().unlock();
        }
    }

    public void putWarp(final String name, final StoredLocation location) {
        blockingChange(proposed -> { proposed.warps.put(normalize(name), java.util.Objects.requireNonNull(location)); return null; });
        warpsChanged();
    }

    public boolean putWarpIfAbsent(final String name, final StoredLocation location) {
        boolean changed=blockingChange(proposed -> proposed.warps.putIfAbsent(normalize(name), java.util.Objects.requireNonNull(location)) == null);
        if(changed)warpsChanged();return changed;
    }

    public boolean removeWarp(final String name) {
        boolean changed=blockingChange(proposed -> proposed.warps.remove(normalize(name)) != null);
        if(changed)warpsChanged();return changed;
    }

    public Optional<StoredLocation> warp(final String name) {
        lock.readLock().lock();
        try {
            return Optional.ofNullable(warps.get(normalize(name)));
        } finally {
            lock.readLock().unlock();
        }
    }

    public Map<String, StoredLocation> warps() {
        lock.readLock().lock();
        try {
            return Collections.unmodifiableMap(new LinkedHashMap<>(warps));
        } finally {
            lock.readLock().unlock();
        }
    }

    public void spawn(final StoredLocation location) {
        blockingChange(proposed -> { proposed.spawn = location; return null; });
    }

    public boolean spawnIfAbsent(final StoredLocation location) {
        return blockingChange(proposed -> { if (proposed.spawn != null) return false; proposed.spawn = location; return true; });
    }

    public Optional<StoredLocation> spawn() {
        lock.readLock().lock();
        try {
            return Optional.ofNullable(spawn);
        } finally {
            lock.readLock().unlock();
        }
    }

    public void firstSpawn(final StoredLocation location) {
        blockingChange(proposed -> { proposed.firstSpawn = location; return null; });
    }

    public Optional<StoredLocation> firstSpawn() {
        lock.readLock().lock();
        try {
            return Optional.ofNullable(firstSpawn);
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public synchronized void close() {
        lock.writeLock().lock();
        try { closed.set(true); }
        finally { lock.writeLock().unlock(); }
        flushBlocking();
    }

    public synchronized void flushBlocking() {
        if (recoveryPaused) return; // Never overwrite an unresolved setup transaction during shutdown.
        if (!loadedSuccessfully) return;
        if (dirty.getAndSet(false) || !Files.isRegularFile(file)) {
            if (!saveSnapshot()) {
                dirty.set(true);
            }
        }
    }

    public synchronized void flushOrThrow() {
        if (recoveryPaused) throw new StorageUnavailableException("Location writes paused for file recovery; an owner must back up, restart and review.");
        if (!loadedSuccessfully) throw new IllegalStateException("Location data was not loaded safely");
        if (dirty.getAndSet(false) || !Files.isRegularFile(file)) {
            if (!saveSnapshot()) {
                dirty.set(true);
                throw new IllegalStateException("Location storage could not be persisted; import is not durable");
            }
        }
    }

    /** Setup-only durable write. Call off-thread; restores runtime values if persistence fails. */
    public synchronized void saveSetupSpawns(final StoredLocation regular, final StoredLocation first,
                                              final StoredLocation expectedRegular, final StoredLocation expectedFirst) {
        lock.writeLock().lock();
        try {
            if (!java.util.Objects.equals(spawn, expectedRegular)
                    || !java.util.Objects.equals(firstSpawn, expectedFirst))
                throw new IllegalStateException("Spawn locations changed while setup was open. Reopen setup and review again.");
            saveSetupSpawns(regular, first);
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** Unconditional setup write retained for callers that do not hold a reviewed draft. */
    public synchronized void saveSetupSpawns(final StoredLocation regular, final StoredLocation first) {
        lock.writeLock().lock();
        try {
            ensureWritable();
            final StoredLocation oldSpawn = spawn;
            final StoredLocation oldFirst = firstSpawn;
            if (regular != null) spawn = regular;
            if (first != null) firstSpawn = first;
            if (!saveSnapshot()) {
                spawn = oldSpawn;
                firstSpawn = oldFirst;
                throw new IllegalStateException("Spawn storage failed. Previous spawn locations remain active.");
            }
        } finally {
            lock.writeLock().unlock();
        }
    }

    private void queueSave() {
        if (closed.get()) return;
        dirty.set(true);
        if (!saving.compareAndSet(false, true)) {
            return;
        }
        metrics.queue();
        scheduler.runAsync(() -> {
            boolean persistenceFailed = false;
            try {
                do {
                    dirty.set(false);
                    if (!saveSnapshot()) {
                        dirty.set(true);
                        persistenceFailed = true;
                        break;
                    }
                } while (dirty.get() && !closed.get());
            } finally {
                metrics.dequeue();
                saving.set(false);
                // A later mutation may retry a failed write. Do not immediately reschedule
                // here: a permanently unwritable disk must never create a hot retry loop.
                if (dirty.get() && !persistenceFailed) {
                    queueSave();
                }
            }
        }, () -> {
            metrics.dequeue();
            saving.set(false);
            // Dirty data is still flushed by close(); rejected workers must not perform disk I/O.
        });
    }

    private synchronized boolean saveSnapshot() {
        if (recoveryPaused) return false;
        final Snapshot snapshot = snapshot();
        try {
            AtomicYamlStore.write(file, serialize(snapshot), "locations-save");
            return true;
        } catch (final IOException exception) {
            plugin.getLogger().log(Level.SEVERE, "Could not persist location data to " + file, exception);
            return false;
        }
    }

    /** Serialize against other saves, but never hold the region-reader lock during journal/disk I/O. */
    public synchronized void saveSetupTransaction(final StoredLocation regular, final StoredLocation first,
                                                  final StoredLocation expectedRegular, final StoredLocation expectedFirst,
                                                  final java.util.function.Consumer<FileTransactionJournal.Change> commit) {
        final Snapshot proposed;
        lock.writeLock().lock();
        try {
            ensureWritable();
            if (!loadedSuccessfully) throw new IllegalStateException("Location data was not loaded safely.");
            if (!java.util.Objects.equals(spawn, expectedRegular) || !java.util.Objects.equals(firstSpawn, expectedFirst))
                throw new IllegalStateException("Spawn locations changed while setup was open. Reopen setup and review again.");
            Snapshot current = snapshot();
            proposed = new Snapshot(current.homes, current.warps, regular == null ? spawn : regular, first == null ? firstSpawn : first);
            setupInProgress = true;
        } finally { lock.writeLock().unlock(); }
        try {
            if (Files.exists(file)) AtomicYamlStore.load(file); // Never replace a corrupt original.
            String before = Files.exists(file) ? Files.readString(file, java.nio.charset.StandardCharsets.UTF_8) : null;
            String relative = plugin.getDataFolder().toPath().toAbsolutePath().normalize()
                    .relativize(file.toAbsolutePath().normalize()).toString().replace('\\', '/');
            commit.accept(new FileTransactionJournal.Change(relative, before, serialize(proposed)));
            lock.writeLock().lock();
            try { spawn = proposed.spawn; firstSpawn = proposed.firstSpawn; }
            finally { lock.writeLock().unlock(); }
        } catch (IOException failure) {
            throw new IllegalStateException("Could not review location storage; setup was not saved.", failure);
        } catch (RuntimeException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof FileTransactionJournal.RecoveryRequiredException) { recoveryPaused = true; break; }
            }
            throw failure;
        } finally {
            lock.writeLock().lock();
            try { setupInProgress = false; }
            finally { lock.writeLock().unlock(); }
        }
    }

    private void ensureWritable() {
        if (closed.get()) throw new IllegalStateException("Location storage is closed");
        if (recoveryPaused) throw new StorageUnavailableException("Location writes paused for file recovery; an owner must back up, restart and review.");
        if (setupInProgress) throw new StorageUnavailableException("Owner setup is saving locations; retry after it finishes.");
        if (locationSaveInProgress) throw new StorageUnavailableException("A location change is saving; please retry in a moment.");
    }

    private static String serialize(final Snapshot snapshot) {
        final YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("schema-version", 1);
        snapshot.homes.forEach((owner, ownerHomes) -> ownerHomes.forEach((name, home) -> {
            String path = "homes." + owner + '.' + name;
            write(yaml, path, home.location());
            if (home.icon() != null) yaml.set(path + ".icon", home.icon());
        }));
        snapshot.warps.forEach((name, location) -> write(yaml, "warps." + name, location));
        if (snapshot.spawn != null) {
            write(yaml, "spawn", snapshot.spawn);
        }
        if (snapshot.firstSpawn != null) {
            write(yaml, "first-spawn", snapshot.firstSpawn);
        }
        return yaml.saveToString();
    }

    private Snapshot snapshot() {
        lock.readLock().lock();
        try {
            final Map<UUID, Map<String, HomeEntry>> homesCopy = new LinkedHashMap<>();
            homes.forEach((owner, ownerHomes) -> homesCopy.put(owner, new LinkedHashMap<>(ownerHomes)));
            return new Snapshot(homesCopy, new LinkedHashMap<>(warps), spawn, firstSpawn);
        } finally {
            lock.readLock().unlock();
        }
    }

    private static ConfigurationSection section(final ConfigurationSection parent, final String key) {
        if (!parent.contains(key)) return null;
        if (!parent.isConfigurationSection(key))
            throw new IllegalStateException("Invalid location section: " + parent.getCurrentPath() + "." + key);
        return parent.getConfigurationSection(key);
    }

    private static Optional<StoredLocation> read(final ConfigurationSection section) {
        if (section == null) return Optional.empty();
        if (!section.isString("world") || !(section.get("x") instanceof Number)
                || !(section.get("y") instanceof Number) || !(section.get("z") instanceof Number))
            throw new IllegalStateException("Missing or invalid location coordinates: " + section.getCurrentPath());
        for (String angle : java.util.List.of("yaw", "pitch")) {
            if (section.contains(angle) && !(section.get(angle) instanceof Number))
                throw new IllegalStateException("Invalid location angle: " + section.getCurrentPath() + "." + angle);
        }
        try {
            return Optional.of(new StoredLocation(
                    section.getString("world", ""),
                    section.getDouble("x"),
                    section.getDouble("y"),
                    section.getDouble("z"),
                    (float) section.getDouble("yaw"),
                    (float) section.getDouble("pitch"),
                    section.getString("region"),
                    section.getString("server")
            ));
        } catch (final IllegalArgumentException exception) {
            throw new IllegalStateException("Malformed location: " + section.getCurrentPath(), exception);
        }
    }

    private static void write(final YamlConfiguration yaml, final String path, final StoredLocation location) {
        yaml.set(path + ".world", location.world());
        yaml.set(path + ".x", location.x());
        yaml.set(path + ".y", location.y());
        yaml.set(path + ".z", location.z());
        yaml.set(path + ".yaw", location.yaw());
        yaml.set(path + ".pitch", location.pitch());
        yaml.set(path + ".region", location.region());
        yaml.set(path + ".server", location.server());
    }

    private static String normalize(final String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private static boolean validIconName(String icon) {
        return icon.matches("[A-Z0-9_]{1,64}");
    }

    private static HomeEntry updateLocation(HomeEntry previous, StoredLocation location) {
        return new HomeEntry(location, previous == null ? null : previous.icon());
    }

    private static boolean matches(HomeEntry entry, StoredLocation expected) {
        return entry != null && entry.location().equals(expected);
    }

    private static final class Snapshot {
        final Map<UUID, Map<String, HomeEntry>> homes;
        final Map<String, StoredLocation> warps;
        StoredLocation spawn, firstSpawn;
        Snapshot(Map<UUID, Map<String, HomeEntry>> homes, Map<String, StoredLocation> warps,
                 StoredLocation spawn, StoredLocation firstSpawn) {
            this.homes = homes; this.warps = warps; this.spawn = spawn; this.firstSpawn = firstSpawn;
        }
    }

    /** Legacy primitives are durable but worker-only. Fail before mutation rather than block a region tick. */
    private <T> T blockingChange(java.util.function.Function<Snapshot, T> change) {
        if (org.bukkit.Bukkit.getServer() != null && (org.bukkit.Bukkit.isPrimaryThread()
                || tickThread()))
            throw new StorageUnavailableException("Use the asynchronous location API on server tick threads.");
        lock.readLock().lock();
        try { ensureWritable(); } finally { lock.readLock().unlock(); }
        return blockingChangeSerialized(change);
    }

    private static boolean tickThread() {
        for (Class<?> type = Thread.currentThread().getClass(); type != null; type = type.getSuperclass())
            if (type.getName().contains("TickThread")) return true;
        return false;
    }

    private synchronized <T> T blockingChangeSerialized(java.util.function.Function<Snapshot, T> change) {
        final Snapshot proposed;
        final T result;
        lock.writeLock().lock();
        try {
            ensureWritable();
            if (!loadedSuccessfully) throw new StorageUnavailableException("Location data was not loaded safely.");
            proposed = snapshot(); result = change.apply(proposed);
            if (Boolean.FALSE.equals(result) || result instanceof ImportResult imported
                    && imported.homes() == 0 && imported.warps() == 0 && !imported.spawn()) return result;
            locationSaveInProgress = true;
        } finally { lock.writeLock().unlock(); }
        try {
            AtomicYamlStore.write(file, serialize(proposed), "locations-save");
            lock.writeLock().lock();
            try {
                homes.clear(); homes.putAll(proposed.homes); warps.clear(); warps.putAll(proposed.warps);
                spawn = proposed.spawn; firstSpawn = proposed.firstSpawn; dirty.set(false);
            } finally { lock.writeLock().unlock(); }
            return result;
        } catch (IOException failure) {
            throw new StorageUnavailableException("Location save failed. Previous locations remain active.");
        } finally {
            lock.writeLock().lock(); try { locationSaveInProgress = false; } finally { lock.writeLock().unlock(); }
        }
    }

    public record ImportResult(int homes, int warps, boolean spawn) { }
    /** One worker snapshot/commit for the entire migration; existing destinations win. */
    public ImportResult importMissing(Map<UUID, Map<String, StoredLocation>> incomingHomes,
                                     Map<String, StoredLocation> incomingWarps, StoredLocation incomingSpawn) {
        final ImportResult result = blockingChange(proposed -> {
            int h = 0, w = 0;
            for (var owner : incomingHomes.entrySet()) for (var entry : owner.getValue().entrySet()) {
                if (!NamePolicy.validDestinationName(entry.getKey())) throw new IllegalArgumentException("Invalid imported home name");
                if (proposed.homes.computeIfAbsent(owner.getKey(), ignored -> new LinkedHashMap<>())
                        .putIfAbsent(normalize(entry.getKey()), new HomeEntry(entry.getValue(), null)) == null) h++;
            }
            for (var entry : incomingWarps.entrySet()) {
                if (!NamePolicy.validDestinationName(entry.getKey())) throw new IllegalArgumentException("Invalid imported warp name");
                if (proposed.warps.putIfAbsent(normalize(entry.getKey()), java.util.Objects.requireNonNull(entry.getValue())) == null) w++;
            }
            boolean s = incomingSpawn != null && proposed.spawn == null;
            if (s) proposed.spawn = incomingSpawn;
            return new ImportResult(h, w, s);
        });
        // One notification for the whole committed group, not one per source row.
        // Failed/no-op/home-only migrations must not rebuild unrelated warp views.
        if (result.warps() > 0) warpsChanged();
        return result;
    }
}
