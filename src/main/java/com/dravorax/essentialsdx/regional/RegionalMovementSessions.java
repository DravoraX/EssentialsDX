package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravora.multiregion.api.teleport.TeleportPolicy;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

/** Owner-bound decisions for freezes and jail. SQL runs on the same FIFO as transfer capture. */
final class RegionalMovementSessions implements Listener, RegionalPunishmentCommands.Backend, AutoCloseable {
    private static final long RETRY_DELAY = TimeUnit.SECONDS.toNanos(2);
    private static final long WARNING_INTERVAL = TimeUnit.MINUTES.toNanos(1);
    private static final TeleportPolicy.Decision TRAVEL_BLOCKED = TeleportPolicy.Decision.deny(
            "ESSENTIALSDX_MOVEMENT_RESTRICTED", "Travel is paused while your movement is restricted.");

    private final boolean enabled;
    private final boolean enforceFreeze;
    private final boolean restrictJailTravel;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final RegionalFreezeStore freezeStore;
    private final RegionalJailStore jailStore;
    private final PlayerWriteQueue writes;
    private final Function<UUID, Optional<FencedPlayerWrite>> authority;
    private final Consumer<Player> cancelTravel;
    private final LongSupplier clock;
    private final Logger logger;
    private final ConcurrentHashMap<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final AtomicLong nextWarning = new AtomicLong();
    private volatile boolean closed;

    RegionalMovementSessions(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                             RegionalFreezeStore freezeStore, RegionalJailStore jailStore, PlayerWriteQueue writes,
                             Function<UUID, Optional<FencedPlayerWrite>> authority, Consumer<Player> cancelTravel,
                             LongSupplier clock, Logger logger) {
        var config = configs.file("modules/moderation/config.yml");
        enabled = config.getBoolean("enabled", true);
        enforceFreeze = config.getBoolean("prevent-frozen-movement", true);
        restrictJailTravel = config.getBoolean("prevent-jailed-teleports", true);
        this.scheduler = scheduler;
        this.messages = messages;
        this.freezeStore = freezeStore;
        this.jailStore = jailStore;
        this.writes = writes;
        this.authority = authority;
        this.cancelTravel = cancelTravel;
        this.clock = clock;
        this.logger = logger;
    }

    boolean guardsTravel() { return enabled && (enforceFreeze || restrictJailTravel); }

    void begin(Player player, FencedPlayerWrite lease) {
        if (!enabled) return;
        UUID id = player.getUniqueId();
        var session = bind(player, id, lease);
        if (session != null) hydrate(id, session);
    }

    private Session bind(Player player, UUID id, FencedPlayerWrite lease) {
        if (closed || !hasLease(id, lease)) return null;
        var session = sessions.compute(id, (key, prior) -> prior != null && prior.same(player, lease)
                ? prior : new Session(player, lease));
        if (!closed) return session;
        sessions.remove(id, session);
        return null;
    }

    private void hydrate(UUID id, Session session) {
        if (!(session.state.get() instanceof Loading loading) || loading.waiting(clock.getAsLong())
                || !session.reading.compareAndSet(false, true)) return;
        writes.submit(id, () -> {
            if (!owned(id, session) || session.state.get() != loading) return null;
            return read(id);
        }).whenComplete((policy, error) -> {
            try {
                if (closed || sessions.get(id) != session) return;
                long now = clock.getAsLong();
                if (error != null) {
                    session.state.compareAndSet(loading, new Loading(true, now + RETRY_DELAY));
                    warn(now, error);
                } else if (policy != null && session.state.compareAndSet(loading, policy) && restricted(policy, false)) {
                    deliver(id, session, policy, policy.jail().restricts(now), false);
                }
            } finally { session.reading.set(false); }
        });
    }

    boolean blocksMovement(Player player) { return blocks(player, false); }

    boolean blocksTravel(Player player) { return blocks(player, true); }

    private boolean blocks(Player player, boolean travel) {
        if (!enabled || closed || travel && !guardsTravel()) return false;
        UUID id = player.getUniqueId();
        var session = sessions.get(id);
        if (session == null || session.player != player) return true;
        var state = session.state.get();
        if (state instanceof Loading) hydrate(id, session);
        return restricted(state, travel);
    }

    TeleportPolicy.Decision teleportPolicy(UUID id) {
        if (!guardsTravel() || closed) return TeleportPolicy.Decision.allow();
        final FencedPlayerWrite lease;
        try { lease = authority.apply(id).orElse(null); }
        catch (RuntimeException | LinkageError unavailable) {
            warn(clock.getAsLong(), unavailable);
            return TRAVEL_BLOCKED;
        }
        // An incoming restore cannot have writable authority until MultiRegionDX finishes restoring.
        if (lease == null) return TeleportPolicy.Decision.allow();
        var session = sessions.get(id);
        if (session != null && session.lease.equals(lease) && !restricted(session.state.get(), true))
            return TeleportPolicy.Decision.allow();
        return TRAVEL_BLOCKED;
    }

    boolean allowedToCapture(UUID player) {
        if (!guardsTravel()) return true;
        var stored = jailStore.readMovement(player, enforceFreeze, restrictJailTravel);
        return stored.freeze().active() == null && stored.jail().active() == null;
    }

    @Override
    public CompletableFuture<Integer> mutate(Player player, RegionalPunishmentCommands.Change change,
                                             BooleanSupplier current) {
        var subject = change.target();
        UUID id = subject.id();
        var session = bind(player, id, subject.authority());
        if (session == null) return reject("The target session changed. Try again.");

        State previous = session.state.get();
        boolean jail = change.action().jail();
        var edit = new Editing(previous, jail);
        if (previous instanceof Editing || !session.state.compareAndSet(previous, edit))
            return reject("A movement restriction change is already in progress. Try again.");
        BooleanSupplier authorized = () -> current.getAsBoolean() && !closed
                && sessions.get(id) == session && session.state.get() == edit;
        return writes.submit(id, () -> {
            if (!authorized.getAsBoolean() || !owned(id, session))
                throw new ModerationDeniedException("The target session changed. Try again.");
            // Capture the other family before the transaction. A read failure here cannot
            // turn a committed punishment into an apparent failure.
            Ready baseline = previous instanceof Ready ready ? ready : read(id);
            return jail ? saveJail(id, change, authorized, baseline) : saveFreeze(id, change, authorized, baseline);
        }).thenApply(saved -> {
            var policy = saved.policy();
            if (session.state.compareAndSet(edit, policy) && saved.count() > 0 && (jail || enforceFreeze) && enabled)
                deliver(id, session, policy, jail, change.revoking());
            return saved.count();
        }).whenComplete((value, failure) -> {
            if (failure == null || closed || sessions.get(id) != session) return;
            Throwable cause = failure;
            while (cause instanceof CompletionException && cause.getCause() != null) cause = cause.getCause();
            boolean definitelyUnwritten = cause instanceof ModerationDeniedException || cause instanceof RejectedExecutionException;
            if (session.state.compareAndSet(edit, definitelyUnwritten ? edit.previous() : new Loading(false, 0)) && enabled)
                hydrate(id, session);
        });
    }

    private Saved saveFreeze(UUID id, RegionalPunishmentCommands.Change change, BooleanSupplier authorized, Ready baseline) {
        var actor = new RegionalFreezeStore.Actor(change.actor().id(), change.actor().name(), change.actor().authority());
        var target = new RegionalFreezeStore.Target(id, change.target().name(), change.target().authority());
        var saved = change.revoking()
                ? freezeStore.revoke(change.operation(), actor, target, change.reason(), authorized)
                : new RegionalFreezeStore.Revocation(1, change.preset() == null
                    ? freezeStore.apply(change.operation(), actor, target,
                            change.durationMillis(), change.reason(), change.evidence(), authorized)
                    : freezeStore.apply(change.operation(), actor, target,
                            change.durationMillis(), change.reason(), change.evidence(), change.preset(), authorized));
        var result = saved.snapshot();
        return new Saved(saved.count(), new Ready(active(result.active() != null, result.remainingMillis()), baseline.jail()));
    }

    private Saved saveJail(UUID id, RegionalPunishmentCommands.Change change, BooleanSupplier authorized, Ready baseline) {
        var actor = new RegionalJailStore.Actor(change.actor().id(), change.actor().name(), change.actor().authority());
        var target = new RegionalJailStore.Target(id, change.target().name(), change.target().authority());
        var saved = change.revoking()
                ? jailStore.revoke(change.operation(), actor, target, change.reason(), authorized)
                : new RegionalJailStore.Revocation(1, change.preset() == null
                    ? jailStore.apply(change.operation(), actor, target,
                            change.durationMillis(), change.reason(), change.evidence(), authorized)
                    : jailStore.apply(change.operation(), actor, target,
                            change.durationMillis(), change.reason(), change.evidence(), change.preset(), authorized));
        var result = saved.snapshot();
        return new Saved(saved.count(), new Ready(baseline.freeze(), active(result.active() != null, result.remainingMillis())));
    }

    private void deliver(UUID id, Session session, Ready policy, boolean jail, boolean revoking) {
        try {
            scheduler.runEntity(session.player, () -> {
                if (!owned(id, session) || session.state.get() != policy) return;
                Player player = session.player;
                if (revoking) {
                    var stillRestricted = restricted(policy, false);
                    String key = jail
                            ? stillRestricted ? "moderation.jail-released-frozen" : "moderation.jail-released"
                            : stillRestricted ? "moderation.freeze-released-jailed" : "moderation.freeze-released";
                    messages.send(player, key);
                } else if (restricted(policy, false)) {
                    if (guardsTravel() && restricted(policy, true)) cancelTravel.accept(player);
                    if (player.isInsideVehicle()) player.leaveVehicle();
                    messages.send(player, jail ? "moderation.jail-applied" : "moderation.freeze-applied");
                }
            }, () -> { });
        } catch (RuntimeException | LinkageError failure) {
            warn(clock.getAsLong(), failure);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!(event instanceof PlayerTeleportEvent) && translated(event.getFrom(), event.getTo())
                && blocksMovement(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (translated(event.getFrom(), event.getTo()) && blocksOwnedAction(event.getPlayer(), true)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent event) {
        if (blocksOwnedAction(event.getPlayer(), true)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onMount(EntityMountEvent event) {
        if (event.getEntity() instanceof Player player && blocksOwnedAction(player, false)) event.setCancelled(true);
    }

    private boolean blocksOwnedAction(Player player, boolean travel) {
        if (!enabled || closed || travel && !guardsTravel()) return false;
        UUID id = player.getUniqueId();
        var session = sessions.get(id);
        // Arrival and respawn placement belong to MultiRegionDX until the local lease is writable.
        return session != null && session.player == player && owned(id, session) && restricted(session.state.get(), travel);
    }

    private boolean restricted(State state, boolean travel) {
        boolean jailApplies = !travel || restrictJailTravel;
        if (state instanceof Editing edit) {
            if (edit.jail() ? jailApplies : enforceFreeze) return true;
            state = edit.previous();
        }
        if (!(state instanceof Ready policy)) return true;
        long now = clock.getAsLong();
        return (enforceFreeze && policy.freeze().restricts(now)) || (jailApplies && policy.jail().restricts(now));
    }

    private static boolean translated(Location from, Location to) {
        if (to == null) return false;
        if (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ()) return true;
        try { return !Objects.equals(from.getWorld(), to.getWorld()); }
        catch (IllegalArgumentException unloaded) { return true; }
    }

    void retire(UUID player) { sessions.remove(player); }

    void retire(Player player) {
        sessions.computeIfPresent(player.getUniqueId(), (id, session) -> session.player == player ? null : session);
    }

    private boolean owned(UUID id, Session session) {
        return !closed && sessions.get(id) == session && hasLease(id, session.lease);
    }

    private boolean hasLease(UUID id, FencedPlayerWrite lease) {
        try { return authority.apply(id).filter(lease::equals).isPresent(); }
        catch (RuntimeException | LinkageError unavailable) { return false; }
    }

    private Ready read(UUID id) {
        var policies = jailStore.readMovement(id, enforceFreeze, true);
        return new Ready(active(policies.freeze().active() != null, policies.freeze().remainingMillis()),
                active(policies.jail().active() != null, policies.jail().remainingMillis()));
    }

    private Active active(boolean restricted, long remaining) {
        return new Active(restricted, remaining < 0,
                clock.getAsLong() + TimeUnit.MILLISECONDS.toNanos(Math.max(0, remaining)));
    }

    private void warn(long now, Throwable error) {
        long next = nextWarning.get();
        if ((next == 0 || now - next >= 0) && nextWarning.compareAndSet(next, now + WARNING_INTERVAL))
            logger.warning("Regional movement policy could not be checked or delivered (" + error.getClass().getSimpleName() + ").");
    }

    private static CompletableFuture<Integer> reject(String reason) {
        return CompletableFuture.failedFuture(new ModerationDeniedException(reason));
    }

    @Override public void close() {
        closed = true;
        sessions.clear();
    }

    private sealed interface State permits Loading, Editing, Ready { }
    private record Loading(boolean retry, long nextAttempt) implements State {
        boolean waiting(long now) { return retry && now - nextAttempt < 0; }
    }
    private record Editing(State previous, boolean jail) implements State { }
    private record Active(boolean restricted, boolean permanent, long releaseAt) {
        boolean restricts(long now) { return restricted && (permanent || now - releaseAt < 0); }
    }
    private record Ready(Active freeze, Active jail) implements State { }
    private record Saved(int count, Ready policy) { }
    private static final class Session {
        final Player player;
        final FencedPlayerWrite lease;
        final AtomicReference<State> state = new AtomicReference<>(new Loading(false, 0));
        final AtomicBoolean reading = new AtomicBoolean();

        Session(Player player, FencedPlayerWrite lease) {
            this.player = player;
            this.lease = lease;
        }

        boolean same(Player player, FencedPlayerWrite lease) { return this.player == player && this.lease.equals(lease); }
    }
}
