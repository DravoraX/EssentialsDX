package com.dravorax.essentialsdx.platform;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;

/** Routes region-owned work without linking Folia-only types on Spigot. */
public final class PlatformScheduler implements AutoCloseable {
    private final Plugin plugin;
    private final boolean folia;
    private final ExecutorService asyncExecutor;
    private final TickWorkQueue synchronousChunks;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicInteger pendingTasks = new AtomicInteger();
    private final AtomicInteger activeAsyncTasks = new AtomicInteger();
    private final AtomicInteger repeatingTasks = new AtomicInteger();
    private final Set<QueuedTask> queuedTasks = ConcurrentHashMap.newKeySet();
    private final Set<AsyncTask> asyncTasks = ConcurrentHashMap.newKeySet();
    private final Set<CompletableFuture<Boolean>> chunkLoads = ConcurrentHashMap.newKeySet();
    private final Set<ChunkLease> chunkLeases = ConcurrentHashMap.newKeySet();
    private final Object ticketLock = new Object();
    private final java.util.Map<ChunkKey, Integer> chunkTickets = new java.util.HashMap<>();
    private volatile Method chunkOwnershipMethod;
    private final AtomicBoolean ownershipFailureLogged = new AtomicBoolean();

    public PlatformScheduler(final Plugin plugin) {
        this(plugin, detectFolia(), Executors.newVirtualThreadPerTaskExecutor());
    }

    PlatformScheduler(final Plugin plugin, final boolean folia, final ExecutorService asyncExecutor) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.folia = folia;
        this.asyncExecutor = Objects.requireNonNull(asyncExecutor, "asyncExecutor");
        this.synchronousChunks = new TickWorkQueue(256,
                task -> Bukkit.getScheduler().runTask(plugin, task));
    }

    public boolean isFolia() {
        return folia;
    }

    /** Ownership is rechecked at use time; loaded neighbouring chunks need not share a Folia region. */
    public boolean ownsChunk(World world, int chunkX, int chunkZ) {
        if (closed.get()) return false;
        if (!folia) return Bukkit.isPrimaryThread();
        try {
            Method method = chunkOwnershipMethod;
            if (method == null) {
                method = Bukkit.getServer().getClass().getMethod("isOwnedByCurrentRegion", World.class, int.class, int.class);
                chunkOwnershipMethod = method;
            }
            return Boolean.TRUE.equals(method.invoke(Bukkit.getServer(), world, chunkX, chunkZ));
        } catch (ReflectiveOperationException | RuntimeException failure) {
            if (ownershipFailureLogged.compareAndSet(false, true)) {
                plugin.getLogger().log(Level.WARNING, "Cannot verify Folia chunk ownership; teleport safety fails closed", failure);
            }
            return false;
        }
    }

    /** Bounded parallel preloading; completion never reads block data or blocks a region thread. */
    public CompletionStage<Boolean> loadChunks(java.util.List<Location> locations) {
        if (locations.isEmpty() || locations.size() > 9) return CompletableFuture.completedFuture(false);
        var futures = locations.stream().map(this::loadChunk).map(CompletionStage::toCompletableFuture).toList();
        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                .thenApply(ignored -> futures.stream().allMatch(future -> Boolean.TRUE.equals(future.join())));
    }

    /** A FULL generation future alone does not keep a Folia chunk accessible on a later tick.
     * Retain a bounded footprint until the caller closes it; never read blocks here. */
    public ChunkLease retainChunks(java.util.List<Location> locations) {
        return retainChunks(locations, true);
    }

    public ChunkLease retainChunks(java.util.List<Location> locations, boolean generate) {
        var lease = new ChunkLease();
        if (closed.get() || locations.isEmpty() || locations.size() > 9) {
            lease.ready.complete(false); return lease;
        }
        var distinct = locations.stream().map(location -> new ChunkKey(
                Objects.requireNonNull(location.getWorld()), location.getBlockX() >> 4, location.getBlockZ() >> 4)).distinct().toList();
        chunkLeases.add(lease);
        if (closed.get()) lease.close();
        var pending = distinct.stream().map(key -> retainChunk(key, lease, generate)).toList();
        CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new)).whenComplete((ignored, error) -> {
            boolean success = error == null && !lease.released.get() && !closed.get()
                    && pending.stream().allMatch(future -> Boolean.TRUE.equals(future.getNow(false)));
            if (!success) lease.close();
            if (error != null) lease.ready.completeExceptionally(error); else lease.ready.complete(success);
        });
        return lease;
    }

    private CompletableFuture<Boolean> retainChunk(ChunkKey key, ChunkLease lease, boolean generate) {
        if (!generate && !folia && !supportsAsyncChunkLoading(key.world))
            return retainGeneratedSpigotChunk(key, lease);
        var result = new CompletableFuture<Boolean>();
        try {
            (generate ? loadChunk(key.center()) : loadChunk(key.center(), false)).whenComplete((loaded, error) -> {
                if (error != null) { result.completeExceptionally(error); return; }
                if (!Boolean.TRUE.equals(loaded) || lease.released.get() || closed.get()) { result.complete(false); return; }
                runRegion(key.center(), () -> {
                    try {
                        if (!retainLoadedTicket(key, lease)) { result.complete(false); return; }
                        awaitRetainedChunk(key, lease, result, 20);
                    } catch (RuntimeException failure) { result.completeExceptionally(failure); }
                }, () -> result.complete(false));
            });
        } catch (RuntimeException failure) { result.completeExceptionally(failure); }
        return result;
    }

    /** CraftBukkit getChunkAt(x,z,false) is only a lazy handle, not a disk load.
     * Keep the real load and owner-ticket handoff in the same bounded main-thread step. */
    private CompletableFuture<Boolean> retainGeneratedSpigotChunk(ChunkKey key, ChunkLease lease) {
        return synchronousChunks.submit(() -> {
            if (closed.get() || lease.released.get() || !key.world.isChunkGenerated(key.x, key.z)) return false;
            boolean cold = !key.world.isChunkLoaded(key.x, key.z), loadedByUs = false;
            try {
                if (cold) {
                    loadedByUs = key.world.loadChunk(key.x, key.z, false);
                    if (!loadedByUs) return false; // A partial protochunk is NOT a usable FULL chunk.
                }
                return retainLoadedTicket(key, lease);
            } finally {
                // loadChunk adds Bukkit's generic PLUGIN ticket. Replace only our cold-load
                // request with the reference-counted owner ticket before releasing it.
                // Do not remove a pre-existing generic request from an already-loaded chunk.
                if (loadedByUs) key.world.unloadChunkRequest(key.x, key.z);
            }
        });
    }

    private boolean retainLoadedTicket(ChunkKey key, ChunkLease lease) {
        synchronized (ticketLock) {
            if (closed.get() || lease.released.get()) return false;
            // Paper/Spigot may synchronously load in addPluginChunkTicket: require loaded.
            // Folia's native API instead queues ticket promotion asynchronously.
            if (!folia && !key.world.isChunkLoaded(key.x, key.z)) return false;
            int references = chunkTickets.getOrDefault(key, 0);
            if (references == 0) key.world.addPluginChunkTicket(key.x, key.z, plugin);
            chunkTickets.put(key, references + 1); lease.keys.add(key);
            return true;
        }
    }

    private void awaitRetainedChunk(ChunkKey key, ChunkLease lease, CompletableFuture<Boolean> result, int attempts) {
        if (closed.get() || lease.released.get()) { result.complete(false); return; }
        if (ownsChunk(key.world, key.x, key.z) && key.world.isChunkLoaded(key.x, key.z)) {
            result.complete(true); return;
        }
        if (attempts <= 0) { result.complete(false); return; }
        runRegion(key.center(), () -> {
            try { awaitRetainedChunk(key, lease, result, attempts - 1); }
            catch (RuntimeException failure) { result.completeExceptionally(failure); }
        }, () -> result.complete(false));
    }

    private void releaseTicket(ChunkKey key) {
        runRegion(key.center(), () -> {
            synchronized (ticketLock) {
                Integer references = chunkTickets.get(key);
                if (references == null) return;
                if (references > 1) chunkTickets.put(key, references - 1);
                else {
                    key.world.removePluginChunkTicket(key.x, key.z, plugin);
                    chunkTickets.remove(key);
                }
            }
        }, () -> { }); // close() removes all remaining tickets after rejecting queued work.
    }

    public final class ChunkLease implements AutoCloseable {
        private final CompletableFuture<Boolean> ready = new CompletableFuture<>();
        private final AtomicBoolean released = new AtomicBoolean();
        private final java.util.List<ChunkKey> keys = new java.util.ArrayList<>(); // ticketLock
        private ChunkLease() { }
        public CompletionStage<Boolean> ready() { return ready; }
        @Override public void close() {
            if (!released.compareAndSet(false, true)) return;
            final java.util.List<ChunkKey> acquired;
            synchronized (ticketLock) { acquired = java.util.List.copyOf(keys); keys.clear(); }
            chunkLeases.remove(this);
            acquired.forEach(PlatformScheduler.this::releaseTicket);
            // Do not falsely settle pending native I/O: RTP admission holds that budget until completion.
        }
    }

    private record ChunkKey(World world, int x, int z) {
        Location center() { return new Location(world, x * 16.0 + 8, 0, z * 16.0 + 8); }
    }

    public int retainedChunks() { synchronized (ticketLock) { return chunkTickets.size(); } }

    public void runAsync(final Runnable task) {
        runAsync(task, () -> { });
    }

    /** Rejection runs once only if the worker never starts; it must not access Bukkit state. */
    public void runAsync(final Runnable task, final Runnable rejected) {
        final AsyncTask work = new AsyncTask(task, rejected);
        activeAsyncTasks.incrementAndGet();
        asyncTasks.add(work);
        if (closed.get()) { work.reject(); return; }
        try { asyncExecutor.execute(work); }
        catch (final java.util.concurrent.RejectedExecutionException failure) {
            work.reject();
            if (!closed.get()) throw failure;
        }
    }

    public int pendingTasks() {
        return pendingTasks.get();
    }

    public int activeAsyncTasks() {
        return activeAsyncTasks.get();
    }

    public int repeatingTasks() {
        return repeatingTasks.get();
    }

    public void runGlobal(final Runnable task) {
        runGlobal(task, () -> { });
    }

    public void runGlobal(final Runnable task, final Runnable rejected) {
        if (closed.get()) { rejected.run(); return; }
        final QueuedTask queued = enqueue(task, rejected);
        try {
            if (!folia) {
                Bukkit.getScheduler().runTask(plugin, queued);
                return;
            }
            final Object scheduler = Bukkit.getServer().getClass().getMethod("getGlobalRegionScheduler")
                    .invoke(Bukkit.getServer());
            scheduler.getClass().getMethod("execute", Plugin.class, Runnable.class)
                    .invoke(scheduler, plugin, queued);
        } catch (final ReflectiveOperationException exception) {
            queued.reject();
            logSchedulingFailure("global", exception);
        } catch (final RuntimeException exception) {
            queued.reject();
            if (!closed.get()) plugin.getLogger().log(Level.WARNING, "Unable to schedule global work", exception);
        }
    }

    /** Starts one lightweight global repeating task and returns a cancellation handle. */
    public Runnable runGlobalAtFixedRate(final Runnable task, final long initialDelayTicks,
                                         final long periodTicks) {
        return runGlobalAtFixedRate(task, initialDelayTicks, periodTicks, () -> { });
    }

    public Runnable runGlobalAtFixedRate(final Runnable task, final long initialDelayTicks,
                                         final long periodTicks, final Runnable rejected) {
        if (closed.get()) { rejected.run(); return () -> { }; }
        final long delay = Math.max(1L, initialDelayTicks);
        final long period = Math.max(1L, periodTicks);
        if (!folia) {
            try {
                final org.bukkit.scheduler.BukkitTask scheduled = Bukkit.getScheduler()
                        .runTaskTimer(plugin, guard(task), delay, period);
                repeatingTasks.incrementAndGet();
                return once(() -> {
                    try { scheduled.cancel(); }
                    finally { repeatingTasks.updateAndGet(value -> Math.max(0, value - 1)); }
                });
            } catch (RuntimeException failure) {
                rejected.run();
                if (!closed.get()) plugin.getLogger().log(Level.WARNING, "Unable to schedule repeating global work", failure);
                return () -> { };
            }
        }
        try {
            final Object scheduler = Bukkit.getServer().getClass().getMethod("getGlobalRegionScheduler")
                    .invoke(Bukkit.getServer());
            final Method method = scheduler.getClass().getMethod(
                    "runAtFixedRate", Plugin.class, java.util.function.Consumer.class, long.class, long.class);
            final java.util.concurrent.atomic.AtomicReference<Object> handle = new java.util.concurrent.atomic.AtomicReference<>();
            final java.util.function.Consumer<Object> consumer = scheduledTask -> {
                handle.compareAndSet(null, scheduledTask);
                guard(task).run();
            };
            final Object scheduled = method.invoke(scheduler, plugin, consumer, delay, period);
            handle.compareAndSet(null, scheduled);
            repeatingTasks.incrementAndGet();
            return once(() -> {
                cancelFoliaTask(handle.get());
                repeatingTasks.updateAndGet(value -> Math.max(0, value - 1));
            });
        } catch (final ReflectiveOperationException exception) {
            rejected.run();
            logSchedulingFailure("repeating global", exception);
            return () -> { };
        } catch (final RuntimeException exception) {
            rejected.run();
            if (!closed.get()) plugin.getLogger().log(Level.WARNING, "Unable to schedule repeating global work", exception);
            return () -> { };
        }
    }

    public void runRegion(final Location location, final Runnable task) {
        runRegion(location, task, () -> { });
    }

    /** Rejection/shutdown callback must only release plugin state, never access world state. */
    public void runRegion(final Location location, final Runnable task, final Runnable rejected) {
        Objects.requireNonNull(location, "location");
        if (closed.get()) { rejected.run(); return; }
        final World world = Objects.requireNonNull(location.getWorld(), "location world");
        final QueuedTask queued = enqueue(task, rejected);
        try {
            if (!folia) {
                Bukkit.getScheduler().runTask(plugin, queued);
                return;
            }
            final Object scheduler = Bukkit.getServer().getClass().getMethod("getRegionScheduler")
                    .invoke(Bukkit.getServer());
            scheduler.getClass().getMethod("execute", Plugin.class, World.class, int.class, int.class, Runnable.class)
                    .invoke(scheduler, plugin, world, location.getBlockX() >> 4, location.getBlockZ() >> 4, queued);
        } catch (final ReflectiveOperationException exception) {
            queued.reject();
            logSchedulingFailure("region", exception);
        } catch (final RuntimeException exception) {
            queued.reject();
            if (!closed.get()) plugin.getLogger().log(Level.WARNING, "Unable to schedule region work", exception);
        }
    }

    public void runEntity(final Entity entity, final Runnable task, final Runnable retired) {
        runLaterEntity(entity, task, retired, 1L);
    }

    public void runLaterEntity(final Entity entity, final Runnable task, final Runnable retired, final long delayTicks) {
        Objects.requireNonNull(entity, "entity");
        if (closed.get()) { retired.run(); return; }
        final QueuedTask queued = enqueue(() -> {
            // Spigot's isOnline() checks UUID presence, so an old CraftPlayer can
            // report online after that account reconnects. Bukkit tasks must be
            // bound to the exact login; Folia's native entity scheduler already
            // retires callbacks belonging to the old entity.
            if (entity instanceof org.bukkit.entity.Player player && (!player.isOnline()
                    || !folia && Bukkit.getPlayer(player.getUniqueId()) != player)) retired.run();
            else task.run();
        }, retired);
        try {
            if (!folia) {
                Bukkit.getScheduler().runTaskLater(plugin, queued, Math.max(0L, delayTicks));
                return;
            }
            final Object scheduler = entity.getClass().getMethod("getScheduler").invoke(entity);
            final Method execute = scheduler.getClass().getMethod(
                    "execute", Plugin.class, Runnable.class, Runnable.class, long.class);
            final Object accepted = execute.invoke(scheduler, plugin, queued, (Runnable) queued::reject, Math.max(1L, delayTicks));
            // A retired EntityScheduler returns false and invokes NEITHER callback.
            if (Boolean.FALSE.equals(accepted)) queued.reject();
        } catch (final ReflectiveOperationException exception) {
            queued.reject();
            logSchedulingFailure("entity", exception);
        } catch (final RuntimeException exception) {
            queued.reject();
            if (!closed.get()) plugin.getLogger().log(Level.WARNING, "Unable to schedule entity work", exception);
        }
    }

    /** Uses Paper/Folia's asynchronous API. Only Spigot requires a main-thread chunk load. */
    public CompletionStage<Boolean> loadChunk(final Location location) {
        return loadChunk(location, true);
    }

    public boolean supportsAsyncChunkLoading(World world) {
        try { world.getClass().getMethod("getChunkAtAsync", int.class, int.class, boolean.class); return true; }
        catch (NoSuchMethodException absent) { return false; }
    }

    public CompletionStage<Boolean> loadChunk(final Location location, final boolean generate) {
        if (closed.get()) return CompletableFuture.completedFuture(false);
        final World world = Objects.requireNonNull(location.getWorld(), "location world");
        final int x = location.getBlockX() >> 4;
        final int z = location.getBlockZ() >> 4;
        try {
            final Method method = world.getClass().getMethod("getChunkAtAsync", int.class, int.class, boolean.class);
            final Object loaded = method.invoke(world, x, z, generate);
            if (loaded instanceof CompletionStage<?> stage) {
                final CompletableFuture<Boolean> result = new CompletableFuture<>();
                chunkLoads.add(result);
                result.whenComplete((value, error) -> chunkLoads.remove(result));
                if (closed.get()) result.complete(false);
                else stage.whenComplete((chunk, error) -> {
                    if (error != null) result.completeExceptionally(error);
                    else result.complete(chunk != null && !closed.get());
                });
                return result;
            }
            return CompletableFuture.failedFuture(new IllegalStateException("Async chunk API returned no completion stage"));
        } catch (final NoSuchMethodException absent) {
            if (folia) return CompletableFuture.failedFuture(new IllegalStateException("Folia async chunk API is unavailable", absent));
            // One load per server tick across all callers, not nine loads per footprint
            // per player in one tick. Never move Bukkit generation onto an async worker.
            // A single native load can still stall; this bounds concurrency, not latency.
            return synchronousChunks.submit(() -> {
                if (closed.get()) return false;
                if (generate) return world.getChunkAt(x, z) != null;
                if (!world.isChunkGenerated(x, z)) return false;
                if (world.isChunkLoaded(x, z)) return true;
                boolean loaded = world.loadChunk(x, z, false);
                // This low-level preload has no retention promise. Call retainChunks when
                // later callbacks need ownership, rather than leaving a generic ticket forever.
                if (loaded) world.unloadChunkRequest(x, z);
                return loaded;
            });
        } catch (final ReflectiveOperationException failure) {
            return CompletableFuture.failedFuture(failure instanceof InvocationTargetException invocation
                    && invocation.getCause() != null ? invocation.getCause() : failure);
        }
    }

    private Runnable guard(final Runnable task) {
        Objects.requireNonNull(task, "task");
        return () -> {
            if (closed.get()) {
                return;
            }
            try {
                task.run();
            } catch (final RuntimeException exception) {
                plugin.getLogger().log(Level.SEVERE, "Unhandled scheduled EssentialsDX task failure", exception);
            }
        };
    }

    private QueuedTask enqueue(final Runnable task, final Runnable rejected) {
        final QueuedTask queued = new QueuedTask(task, rejected);
        pendingTasks.incrementAndGet();
        queuedTasks.add(queued);
        if (closed.get()) queued.reject();
        return queued;
    }

    private static Runnable once(final Runnable task) {
        final AtomicBoolean done = new AtomicBoolean();
        return () -> { if (done.compareAndSet(false, true)) task.run(); };
    }

    private final class AsyncTask implements Runnable {
        private final Runnable task;
        private final Runnable rejected;
        private final AtomicBoolean claimed = new AtomicBoolean();

        private AsyncTask(final Runnable task, final Runnable rejected) {
            this.task = Objects.requireNonNull(task, "task");
            this.rejected = Objects.requireNonNull(rejected, "rejected");
        }

        @Override public void run() {
            if (!claimed.compareAndSet(false, true)) return;
            asyncTasks.remove(this);
            try {
                if (closed.get()) rejected.run();
                else task.run();
            } catch (final RuntimeException failure) {
                plugin.getLogger().log(Level.SEVERE, "Unhandled asynchronous EssentialsDX task failure", failure);
            } finally { activeAsyncTasks.decrementAndGet(); }
        }

        private void reject() {
            if (!claimed.compareAndSet(false, true)) return;
            asyncTasks.remove(this);
            try { rejected.run(); }
            catch (final RuntimeException failure) {
                plugin.getLogger().log(Level.WARNING, "Asynchronous operation cleanup failed", failure);
            } finally { activeAsyncTasks.decrementAndGet(); }
        }
    }

    private final class QueuedTask implements Runnable {
        private final Runnable task;
        private final Runnable rejected;
        private final AtomicBoolean completed = new AtomicBoolean();

        private QueuedTask(final Runnable task, final Runnable rejected) {
            this.task = Objects.requireNonNull(task, "task");
            this.rejected = Objects.requireNonNull(rejected, "rejected");
        }

        private boolean claim() {
            if (!completed.compareAndSet(false, true)) return false;
            queuedTasks.remove(this);
            pendingTasks.updateAndGet(value -> Math.max(0, value - 1));
            return true;
        }

        @Override public void run() {
            if (!claim()) return;
            try {
                if (closed.get()) rejected.run();
                else task.run();
            } catch (final RuntimeException failure) {
                plugin.getLogger().log(Level.SEVERE, "Unhandled scheduled EssentialsDX task failure", failure);
            }
        }

        private void reject() {
            if (!claim()) return;
            try { rejected.run(); }
            catch (final RuntimeException failure) {
                plugin.getLogger().log(Level.WARNING, "Scheduled operation cleanup failed", failure);
            }
        }
    }

    private void logSchedulingFailure(final String kind, final ReflectiveOperationException exception) {
        final Throwable cause = exception instanceof InvocationTargetException && exception.getCause() != null
                ? exception.getCause() : exception;
        plugin.getLogger().log(Level.SEVERE,
                "Unable to schedule " + kind + " work safely on Folia; the operation was not executed", cause);
    }

    private void cancelFoliaTask(final Object task) {
        if (task == null) {
            return;
        }
        try {
            // Folia's concrete scheduled-task implementation is package-private. Invoking
            // its otherwise public cancel method fails Java access checks, so always call
            // through Folia's public API interface instead.
            final Class<?> scheduledTaskType = Class.forName(
                    "io.papermc.paper.threadedregions.scheduler.ScheduledTask",
                    false,
                    Bukkit.getServer().getClass().getClassLoader());
            scheduledTaskType.getMethod("cancel").invoke(task);
        } catch (final ReflectiveOperationException exception) {
            logSchedulingFailure("task cancellation", exception);
        }
    }

    private static boolean detectFolia() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer", false,
                    PlatformScheduler.class.getClassLoader());
            return true;
        } catch (final ClassNotFoundException ignored) {
            return false;
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            synchronousChunks.close();
            chunkLeases.forEach(ChunkLease::close);
            queuedTasks.forEach(QueuedTask::reject);
            asyncTasks.forEach(AsyncTask::reject);
            chunkLoads.forEach(result -> result.complete(false));
            synchronized (ticketLock) {
                chunkTickets.keySet().stream().map(ChunkKey::world).distinct().forEach(world -> {
                    try { world.removePluginChunkTickets(plugin); }
                    catch (RuntimeException failure) { plugin.getLogger().log(Level.WARNING, "Chunk ticket cleanup failed", failure); }
                });
                chunkTickets.clear();
            }
            // Folia owns region/entity task retirement when a plugin disables;
            // BukkitScheduler is deliberately unavailable there.
            if (!folia) {
                try { Bukkit.getScheduler().cancelTasks(plugin); }
                catch (final RuntimeException failure) {
                    plugin.getLogger().log(Level.WARNING, "Unable to cancel Bukkit tasks during shutdown", failure);
                }
            }
            // An admitted writer may be writing or forcing a durable snapshot.
            // Reject unstarted work and give running tasks time to finish.
            asyncExecutor.shutdown();
            try {
                if (!asyncExecutor.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS)) {
                    asyncExecutor.shutdownNow();
                    if (!asyncExecutor.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS))
                        plugin.getLogger().warning("Worker shutdown timed out; inspect storage recovery records before retrying operations.");
                }
            } catch (InterruptedException interrupted) {
                asyncExecutor.shutdownNow();
                Thread.currentThread().interrupt();
            }
            pendingTasks.set(0);
            repeatingTasks.set(0);
        }
    }
}
