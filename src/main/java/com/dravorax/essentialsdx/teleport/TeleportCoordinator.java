package com.dravorax.essentialsdx.teleport;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.api.service.TeleportService;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProvider;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.user.UserStateService;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.logging.Level;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class TeleportCoordinator implements TeleportService, AutoCloseable {
    private final JavaPlugin plugin;
    private final ConfigurationManager configurations;
    private final PlatformScheduler scheduler;
    private final RegionProviderRegistry regions;
    private final MessageService messages;
    private final UserStateService users;
    private final Function<UUID, String> teleportRestriction;
    private final SafetyValidator safety = new SafetyValidator();
    private final ConcurrentHashMap<UUID, TeleportOperation> active = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Preparation> preparations = new ConcurrentHashMap<>();
    private final CombatTags combat = new CombatTags();
    private static final java.util.List<String> COMBAT_REASONS = java.util.List.of(
            "home", "warp", "spawn", "back", "tpa", "tpahere", "rtp", "hub", "top", "jump");
    private final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
    private final LongAdder completed = new LongAdder();
    private final LongAdder cancelled = new LongAdder();
    private final LongAdder failed = new LongAdder();

    public TeleportCoordinator(final JavaPlugin plugin, final ConfigurationManager configurations,
                               final PlatformScheduler scheduler, final RegionProviderRegistry regions,
                               final MessageService messages, final UserStateService users) {
        this(plugin, configurations, scheduler, regions, messages, users, id -> null);
    }

    public TeleportCoordinator(final JavaPlugin plugin, final ConfigurationManager configurations,
                               final PlatformScheduler scheduler, final RegionProviderRegistry regions,
                               final MessageService messages, final UserStateService users,
                               final Function<UUID, String> teleportRestriction) {
        this.plugin = plugin;
        this.configurations = configurations;
        this.scheduler = scheduler;
        this.regions = regions;
        this.messages = messages;
        this.users = users;
        this.teleportRestriction = teleportRestriction;
    }

    @Override
    public CompletionStage<Boolean> request(final Player player, final StoredLocation destination, final String reason) {
        return request(player, destination, reason, () -> true);
    }

    @Override
    public CompletionStage<Boolean> request(final Player player, final StoredLocation destination, final String reason,
                                           final BooleanSupplier stillAllowed) {
        final var presentation = TeleportPresentation.resolve(configurations, reason);
        final boolean bypass = configurations.file("modules/teleport/config.yml").getBoolean("allow-delay-bypass", true)
                && player.hasPermission("essentialsdx.teleport.delay.bypass");
        return requestWithDelay(player, destination, reason, bypass ? 0 : presentation.delay(), presentation, false,
                () -> commandAllowed(player, reason) && combatAllowed(player, reason) && stillAllowed.getAsBoolean());
    }

    /** Used for deterministic lifecycle placement where a player must not wait at a transient join location. */
    public CompletionStage<Boolean> requestImmediate(final Player player, final StoredLocation destination,
                                                     final String reason) {
        return requestImmediate(player, destination, reason, () -> true);
    }

    /** Lifecycle policy must remain valid through asynchronous destination preparation. */
    public CompletionStage<Boolean> requestImmediate(final Player player, final StoredLocation destination,
                                                     final String reason, final BooleanSupplier stillAllowed) {
        return requestWithDelay(player, destination, reason, 0, null, false, stillAllowed);
    }

    /** An interaction with a live backend player must never become a proxy handoff. */
    public CompletionStage<Boolean> requestImmediateLocal(final Player player, final StoredLocation destination,
                                                          final String reason, final BooleanSupplier stillAllowed) {
        return requestWithDelay(player, destination, reason, 0, null, true, stillAllowed);
    }

    private CompletionStage<Boolean> requestWithDelay(final Player player, final StoredLocation destination,
                                                      final String reason, final int delay,
                                                      final TeleportPresentation presentation, final boolean localOnly,
                                                      final BooleanSupplier stillAllowed) {
        if (closed.get() || !player.isOnline()) return CompletableFuture.completedFuture(false);
        try {
            if (blockedByModeration(player) || !stillAllowed.getAsBoolean()) return CompletableFuture.completedFuture(false);
        } catch (final RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        final RegionProvider provider = regions.active();
        final StoredLocation origin = StoredLocation.from(player.getLocation(), provider.currentRegion(player), null);
        final UUID playerId = player.getUniqueId();
        final TeleportOperation operation = new TeleportOperation(playerId, origin, destination, reason, stillAllowed);
        final Preparation preparation = preparations.remove(playerId);
        if (preparation != null) preparation.cancellation.run();
        while (true) {
            final TeleportOperation replaced = active.putIfAbsent(playerId, operation);
            if (replaced == null) break;
            if (replaced.state() == TeleportState.TELEPORTING) {
                messages.send(player, "teleport.in-progress");
                return CompletableFuture.completedFuture(false);
            }
            if (replaced.cancel()) {
                cancelled.increment();
                messages.send(player, "teleport.busy");
            } else if (replaced.state() == TeleportState.TELEPORTING) {
                // The queued entity callback may have claimed movement after the
                // first state read. Never evict an operation already in flight.
                messages.send(player, "teleport.in-progress");
                return CompletableFuture.completedFuture(false);
            }
            active.remove(playerId, replaced);
        }
        final long started = System.nanoTime();
        operation.completion().whenComplete((success, error) -> {
            active.remove(playerId, operation);
            com.dravorax.essentialsdx.diagnostics.OperationMetrics.named("teleport-total")
                    .record(System.nanoTime() - started, error == null && Boolean.TRUE.equals(success));
            if (delay > 0 && presentation != null && !closed.get()) scheduler.runEntity(player, () -> {
                // A completed older operation must never erase a newer operation's countdown.
                if (!active.containsKey(playerId) && player.isOnline()) presentation.clear(player, messages);
            }, () -> { });
        });
        if (closed.get()) {
            operation.shutdown();
            return operation.completion();
        }
        try { countdown(player, operation, delay, presentation, localOnly); }
        catch (final RuntimeException failure) { fail(player, operation, "error.internal", failure); }
        return operation.completion();
    }

    private void countdown(final Player player, final TeleportOperation operation, final int remainingSeconds,
                           final TeleportPresentation presentation, final boolean localOnly) {
        if (operation.state() != TeleportState.COUNTDOWN || !allowed(player, operation)) {
            operation.cancel();
            return;
        }
        if (remainingSeconds <= 0) {
            beginTransfer(player, operation, localOnly);
            return;
        }
        presentation.show(player, messages, operation.reason(), remainingSeconds);
        scheduler.runLaterEntity(player,
                () -> {
                    try { countdown(player, operation, remainingSeconds - 1, presentation, localOnly); }
                    catch (RuntimeException failure) { fail(player, operation, "error.internal", failure); }
                },
                operation::cancel,
                20L);
    }

    private void beginTransfer(final Player player, final TeleportOperation operation, final boolean localOnly) {
        if (!allowed(player, operation)) return;
        if (!operation.transition(TeleportState.COUNTDOWN, TeleportState.TRANSFERRING)) {
            return;
        }
        final RegionProvider provider = regions.active();
        if (provider.isLocal(operation.destination())) {
            beginLocalTransfer(player, operation);
            return;
        }
        if (localOnly) {
            fail(player, operation, "error.no-destination", null);
            return;
        }
        if (!operation.transition(TeleportState.TRANSFERRING, TeleportState.TELEPORTING)) return;
        provider.prepareTransfer(player, operation.destination()).whenComplete((prepared, transferError) -> {
            if (transferError != null || !Boolean.TRUE.equals(prepared)) {
                fail(player, operation, "error.no-destination", transferError);
                return;
            }
            // A non-local provider owns the completed handoff. Do not touch the
            // player from this arbitrary completion thread or attempt a local teleport.
            if (operation.finish(true)) {
                users.previousLocation(operation.playerId(), operation.origin());
                completed.increment();
            }
        });
    }

    private void beginLocalTransfer(final Player player, final TeleportOperation operation) {
        if (!operation.transition(TeleportState.TRANSFERRING, TeleportState.VALIDATING)) {
            return;
        }
        final Optional<Location> resolved = operation.destination().resolveLocal(plugin.getServer());
        if (resolved.isEmpty()) {
            fail(player, operation, "error.no-destination", null);
            return;
        }
        final Location destination = resolved.get();
        final boolean checks = configurations.file("modules/teleport/config.yml").getBoolean("safety-checks", true);
        final var home = configurations.file("modules/homes/config.yml");
        final boolean recovery = checks && operation.reason().equals("home") && home.getBoolean("safe-recovery.enabled", true);
        final int radius = recovery ? Math.max(0, Math.min(4, home.getInt("safe-recovery.horizontal-radius", 2))) : 0;
        final int vertical = recovery ? Math.max(0, Math.min(4, home.getInt("safe-recovery.vertical-radius", 2))) : 0;
        final int maximumChecks = recovery ? Math.max(1, Math.min(128, home.getInt("safe-recovery.maximum-checks", 64))) : 1;
        var search = new LocalSearch(checks ? SafetyValidator.Dimensions.capture(player) : SafetyValidator.Dimensions.STANDING,
                HomeRecovery.columns(destination, radius), checks, recovery, vertical, maximumChecks);
        operation.completion().whenComplete((success, error) -> search.releaseChunks());
        probeColumn(player, operation, search, 0);
    }

    private void probeColumn(Player player, TeleportOperation operation, LocalSearch search, int index) {
        if (operation.state() != TeleportState.VALIDATING) return;
        search.releaseChunks();
        if (index >= search.columns.size() || search.checks >= search.maximumChecks) {
            traceSafety(operation, "columns-exhausted; checks=" + search.checks + "; unreadable=" + search.unreadable);
            fail(player, operation, "error.unsafe-location", null); return;
        }
        Location destination = search.columns.get(index);
        var chunks = SafetyValidator.chunks(destination, search.dimensions).stream().map(chunk -> chunk.center(destination)).toList();
        var retained = scheduler.retainChunks(chunks);
        search.chunks.set(retained);
        if (operation.state() != TeleportState.VALIDATING) search.releaseChunks();
        retained.ready().whenComplete((loaded, error) -> {
            if (operation.state() != TeleportState.VALIDATING) return;
            if (error != null || !Boolean.TRUE.equals(loaded)) {
                fail(player, operation, "error.no-destination", error);
                return;
            }
            scheduler.runRegion(destination, () -> {
                try { validateColumn(player, operation, search, index); }
                catch (final RuntimeException failure) { fail(player, operation, "error.internal", failure); }
            }, operation::cancel);
        });
    }

    private void validateColumn(Player player, TeleportOperation operation, LocalSearch search, int index) {
        if (operation.state() != TeleportState.VALIDATING) return;
        Location column = search.columns.get(index);
        var world = column.getWorld();
        if (plugin.getServer().getWorld(world.getName()) != world) {
            fail(player, operation, "error.no-destination", null); return;
        }
        if (!search.safetyEnabled) { commitLocal(player, operation, column, search); return; }
        SafetyValidator.ChunkAccess access = (x, z) -> scheduler.ownsChunk(world, x, z);
        if (safety.readable(column, search.dimensions, access)) {
            // Most homes are unchanged: avoid collecting recovery surfaces on the normal path.
            search.checks++;
            if (safety.safe(column, search.dimensions, access)) {
                commitLocal(player, operation, column, search); return;
            }
            var candidates = search.recovery && search.checks < search.maximumChecks
                    ? safety.heights(column, search.dimensions, search.vertical, access) : java.util.List.<Location>of();
            for (Location candidate : candidates) {
                if (candidate.getY() == column.getY()) continue;
                if (operation.state() != TeleportState.VALIDATING) return;
                if (search.checks >= search.maximumChecks) break;
                search.checks++;
                if (safety.safe(candidate, search.dimensions, access)) {
                    commitLocal(player, operation, candidate, search); return;
                }
            }
        } else { search.unreadable++; }
        // Each column gets its own scheduled callback; never scan a whole recovery area in one tick.
        probeColumn(player, operation, search, index + 1);
    }

    private void commitLocal(Player player, TeleportOperation operation, Location destination, LocalSearch search) {
        scheduler.runEntity(player, () -> {
            try {
                // A replacement/cancellation can occur while this callback waits for the entity.
                if (!allowed(player, operation)) return;
                if (search.safetyEnabled && !search.dimensions.contains(SafetyValidator.Dimensions.capture(player))) {
                    traceSafety(operation, "player-dimensions-changed; checked=" + search.dimensions
                            + "; current=" + SafetyValidator.Dimensions.capture(player));
                    fail(player, operation, "error.unsafe-location", null); return;
                }
                if (plugin.getServer().getWorld(destination.getWorld().getName()) != destination.getWorld()) {
                    fail(player, operation, "error.no-destination", null); return;
                }
                if (!operation.transition(TeleportState.VALIDATING, TeleportState.TELEPORTING)) return;
                teleport(player, destination).whenComplete((success, error) -> {
                    if (error != null || !Boolean.TRUE.equals(success)) {
                        fail(player, operation, "error.internal", error);
                        return;
                    }
                    if (!operation.finish(true)) return;
                    users.previousLocation(operation.playerId(), operation.origin());
                    completed.increment();
                    scheduler.runEntity(player, () -> {
                        messages.send(player, "teleport.complete");
                        messages.sound(player, "teleport-complete", 0.65f, 1.1f);
                    }, () -> { });
                });
            } catch (final RuntimeException failure) {
                // Entity dimensions/world access can change while this callback is queued.
                // Always settle the operation instead of leaving the player permanently busy.
                fail(player, operation, "error.internal", failure);
            }
        }, operation::cancel);
    }

    private static final class LocalSearch {
        final SafetyValidator.Dimensions dimensions;
        final java.util.List<Location> columns;
        final boolean safetyEnabled, recovery;
        final int vertical, maximumChecks;
        int checks, unreadable;
        final java.util.concurrent.atomic.AtomicReference<PlatformScheduler.ChunkLease> chunks = new java.util.concurrent.atomic.AtomicReference<>();
        void releaseChunks() { var lease = chunks.getAndSet(null); if (lease != null) lease.close(); }
        LocalSearch(SafetyValidator.Dimensions dimensions, java.util.List<Location> columns, boolean safetyEnabled,
                    boolean recovery, int vertical, int maximumChecks) {
            this.dimensions = dimensions; this.columns = columns; this.safetyEnabled = safetyEnabled;
            this.recovery = recovery; this.vertical = vertical; this.maximumChecks = maximumChecks;
        }
    }

    private CompletionStage<Boolean> teleport(final Player player, final Location destination) {
        final Optional<Method> asynchronous = Arrays.stream(player.getClass().getMethods())
                .filter(method -> method.getName().equals("teleportAsync"))
                .filter(method -> method.getParameterCount() == 1)
                .filter(method -> method.getParameterTypes()[0].equals(Location.class))
                .findFirst();
        if (asynchronous.isPresent()) {
            try {
                final Object result = asynchronous.get().invoke(player, destination);
                if (result instanceof CompletionStage<?> stage) {
                    return stage.thenApply(Boolean.TRUE::equals);
                }
            } catch (final IllegalAccessException | InvocationTargetException exception) {
                return CompletableFuture.failedFuture(unwrap(exception));
            }
        }
        if (scheduler.isFolia()) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "Folia server did not expose teleportAsync(Location)"));
        }
        // This method is already called on the owning entity/main thread.
        try { return CompletableFuture.completedFuture(player.teleport(destination)); }
        catch (final RuntimeException failure) { return CompletableFuture.failedFuture(failure); }
    }

    private boolean allowed(final Player player, final TeleportOperation operation) {
        if (operation.state() == TeleportState.CANCELLED || operation.state() == TeleportState.FAILED
                || operation.state() == TeleportState.COMPLETED) return false;
        if (closed.get() || !player.isOnline()) { operation.shutdown(); return false; }
        try {
            // Folia 1.21.11's async teleport does not reliably call Bukkit's
            // cancellation event. Recheck on the owner before any native move.
            if (!blockedByModeration(player) && operation.stillAllowed()) return true;
            operation.cancel();
        } catch (final RuntimeException failure) {
            fail(player, operation, "error.internal", failure);
        }
        return false;
    }

    /** Owner-thread check with feedback, also used before direct proxy handoffs. */
    public boolean blockedByModeration(final Player player) {
        final String restriction = teleportRestriction.apply(player.getUniqueId());
        if (restriction == null) return false;
        messages.send(player, restriction);
        return true;
    }

    private boolean commandAllowed(final Player player, final String reason) {
        final String command = reason.equals("first-spawn") ? "firstspawn" : reason;
        final String module = switch (command) {
            case "home" -> "homes";
            case "warp" -> "warps";
            case "spawn", "firstspawn" -> "spawn";
            case "back", "tpa", "tpahere" -> "teleport";
            case "rtp" -> "rtp";
            case "top", "jump" -> "utility";
            case "hub" -> "hub";
            default -> null; // Third-party API reasons do not imply command permissions.
        };
        if (module == null) return true;
        final String permission = command.equals("tpahere") ? "tpa" : command;
        final var config = configurations.file("modules/" + module + "/config.yml");
        if (!config.getBoolean("enabled", true) || !config.getBoolean("commands." + command, true)) {
            messages.send(player, "general.feature-unavailable", Map.of("feature", command));
            return false;
        }
        if (!player.hasPermission("essentialsdx.command." + permission)) {
            messages.send(player, "error.no-permission");
            return false;
        }
        return true;
    }

    public void onMove(final Player player, final Location to) {
        final TeleportOperation operation = active.get(player.getUniqueId());
        final Preparation preparation = preparations.get(player.getUniqueId());
        if (operation == null && preparation == null) {
            return;
        }
        if (!configurations.file("modules/teleport/config.yml").getBoolean("cancel-on-movement", true)
                || player.hasPermission("essentialsdx.teleport.move.bypass")) {
            return;
        }
        final var config = configurations.file("modules/teleport/config.yml");
        final double horizontal = Math.max(0.0, Math.min(2.0,
                config.getDouble("movement-cancellation.horizontal-epsilon-blocks", 0.10)));
        final double vertical = Math.max(0.0, Math.min(2.0,
                config.getDouble("movement-cancellation.vertical-epsilon-blocks", 0.10)));
        boolean changed = false;
        if (preparation != null && TeleportOperation.movedFrom(preparation.origin, to, horizontal, vertical)
                && preparations.remove(player.getUniqueId(), preparation)) {
            preparation.cancellation.run();
            changed = true;
        }
        // cancel() refuses an operation already handed to the native teleport API.
        if (operation != null && operation.moved(to, horizontal, vertical) && operation.cancel()) changed = true;
        if (changed) {
            cancelled.increment();
            messages.send(player, "teleport.moved");
            messages.sound(player, "error", 0.5f, 0.8f);
        }
    }

    @Override
    public boolean cancel(final Player player) {
        final Preparation preparation = preparations.remove(player.getUniqueId());
        if (preparation != null) preparation.cancellation.run();
        final TeleportOperation operation = active.get(player.getUniqueId());
        if (operation != null && operation.cancel()) {
            cancelled.increment();
            return true;
        }
        return preparation != null;
    }

    /** Gives a bounded RTP search the same cancellation ownership as a teleport countdown. */
    public boolean prepare(final Player player, final Runnable cancellation) {
        if (closed.get() || !player.isOnline() || blockedByModeration(player) || !combatAllowed(player, "rtp")) return false;
        final TeleportOperation operation = active.get(player.getUniqueId());
        if (operation != null && operation.state() == TeleportState.TELEPORTING) return false;
        cancel(player);
        final Preparation preparation = new Preparation(StoredLocation.from(player.getLocation(),
                regions.active().currentRegion(player), null), cancellation);
        preparations.put(player.getUniqueId(), preparation);
        if (closed.get() && preparations.remove(player.getUniqueId(), preparation)) cancellation.run();
        return !closed.get();
    }

    public void finishPreparation(final UUID player, final Runnable cancellation) {
        preparations.computeIfPresent(player, (id, current) -> current.cancellation == cancellation ? null : current);
    }

    /** Called only on this player's entity scheduler, including for a ranged attacker. */
    public void onCombat(final Player player) {
        final var config = configurations.file("modules/teleport/config.yml");
        if (closed.get() || !player.isOnline() || !config.getBoolean("combat.enabled", true)) return;
        combat.tag(player.getUniqueId(), config.getInt("combat.tag-seconds", 15));
        if (player.hasPermission("essentialsdx.teleport.combat.bypass")) return;
        final Preparation preparation = preparations.get(player.getUniqueId());
        final TeleportOperation operation = active.get(player.getUniqueId());
        boolean stopped = false;
        if (preparation != null && combatProtected("rtp") && preparations.remove(player.getUniqueId(), preparation)) {
            preparation.cancellation.run();
            stopped = true;
        }
        if (operation != null && combatProtected(operation.reason()) && operation.cancel()) stopped = true;
        if (stopped) {
            cancelled.increment();
            messages.send(player, "teleport.combat", Map.of("seconds", combat.remainingSeconds(player.getUniqueId())));
            messages.sound(player, "error", .5f, .8f);
        }
    }

    private boolean combatProtected(final String reason) {
        final var config = configurations.file("modules/teleport/config.yml");
        return config.getBoolean("combat.enabled", true)
                && (config.contains("combat.blocked-reasons") ? config.getStringList("combat.blocked-reasons")
                : COMBAT_REASONS).contains(reason);
    }

    private boolean combatAllowed(final Player player, final String reason) {
        if (!combatProtected(reason) || player.hasPermission("essentialsdx.teleport.combat.bypass")) return true;
        final long seconds = combat.remainingSeconds(player.getUniqueId());
        if (seconds == 0) return true;
        messages.send(player, "teleport.combat", Map.of("seconds", seconds));
        return false;
    }

    public void removePlayer(final Player player) {
        cancel(player);
        final UUID playerId = player.getUniqueId();
        final TeleportOperation operation = active.get(playerId);
        // Retire the disconnected session even when the native handoff cannot be
        // undone. A late callback must not block a reconnect or publish old state.
        if (operation != null) operation.shutdown();
        combat.remove(playerId);
    }

    private record Preparation(StoredLocation origin, Runnable cancellation) { }

    private void fail(final Player player, final TeleportOperation operation, final String messageKey,
                      final Throwable error) {
        if (!operation.finish(false)) return;
        failed.increment();
        scheduler.runEntity(player, () -> {
            if (messageKey.equals("error.internal")) {
                messages.send(player, messageKey, Map.of("reference", operation.id().toString().substring(0, 8)));
            } else {
                messages.send(player, messageKey);
            }
            messages.sound(player, "error", 0.55f, 0.8f);
        }, () -> { });
        if (error != null) {
            plugin.getLogger().log(Level.WARNING,
                    "Teleport " + operation.id() + " failed during " + operation.reason(), error);
        }
    }

    private void traceSafety(TeleportOperation operation, String detail) {
        if (configurations.file("modules/teleport/config.yml").getBoolean("diagnostics.log-safety-rejections", false))
            plugin.getLogger().info("Teleport safety [" + operation.reason() + "] " + detail);
    }

    private static Throwable unwrap(final ReflectiveOperationException exception) {
        return exception instanceof InvocationTargetException invocation && invocation.getCause() != null
                ? invocation.getCause() : exception;
    }

    @Override
    public int activeOperations() {
        return active.size();
    }

    public long completedOperations() { return completed.sum(); }

    public long cancelledOperations() { return cancelled.sum(); }

    public long failedOperations() { return failed.sum(); }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        preparations.values().forEach(preparation -> preparation.cancellation.run());
        preparations.clear();
        active.values().forEach(TeleportOperation::shutdown);
        active.clear();
        combat.clear();
    }
}
