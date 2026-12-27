package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.DravoraMultiRegionApi;
import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.teleport.SafetyValidator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/** Resolves saved cards and staff edits without reading SQL on a Minecraft scheduler. */
final class RegionalSpawns implements RegionalSpawnCommands.Backend, AutoCloseable {
    private final DravoraMultiRegionApi api;
    private final RegionalSettings settings;
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final RegionalPreferences ownership;
    private final Function<UUID, Object> session;
    private final Consumer<Player> activateSession;
    private final PlayerWriteQueue writes;
    private final RegionalSpawnStore store;
    private final RegionalTravel travel;
    private final SafetyValidator safety = new SafetyValidator();
    private final Map<UUID, Object> reads = new ConcurrentHashMap<>();
    private volatile boolean closed;

    RegionalSpawns(DravoraMultiRegionApi api, RegionalSettings settings, ConfigurationManager configs,
                    PlatformScheduler scheduler, RegionalPreferences ownership, Function<UUID, Object> session,
                    Consumer<Player> activateSession,
                    PlayerWriteQueue writes, RegionalSpawnStore store, RegionalTravel travel) {
        this.api = api;
        this.settings = settings;
        this.configs = configs;
        this.scheduler = scheduler;
        this.ownership = ownership;
        this.session = session;
        this.activateSession = activateSession;
        this.writes = writes;
        this.store = store;
        this.travel = travel;
    }

    void go(Player player, String kind, RegionalSettings.Destination choice, BooleanSupplier guard) {
        UUID id = player.getUniqueId();
        Object stamp = stamp(player);
        long revision = configs.revision();
        BooleanSupplier stillAllowed = () -> sessionCurrent(id, stamp) && configs.revision() == revision && guard.getAsBoolean();
        if (stamp == null) {
            travel.say(player, "spawn-unavailable", "<orange>Your worker session is still starting. Try again shortly.</orange>");
            return;
        }
        if (!stillAllowed.getAsBoolean() || !configured(choice)) return;
        var key = key(choice, kind.equals("FIRSTSPAWN"));
        Object request = new Object();
        if (reads.putIfAbsent(id, request) != null) {
            travel.say(player, "spawn-reading", "<muted>A spawn destination is already loading.</muted>");
            return;
        }
        writes.submit(id, () -> sessionCurrent(id, stamp) ? store.find(key) : Optional.<RegionalSpawnStore.Spawn>empty())
                .whenComplete((found, failure) -> scheduler.runEntity(player, () -> {
                    if (!reads.remove(id, request) || !stillAllowed.getAsBoolean()) return;
                    if (failure != null) {
                        travel.say(player, "spawn-unavailable", "<orange>Spawn storage is temporarily unavailable.</orange>");
                        return;
                    }
                    var point = found.map(RegionalSpawnStore.Spawn::point).orElse(key.first() ? null : choice.spawn());
                    if (point == null) {
                        travel.say(player, "firstspawn-missing", "<orange>A first-join spawn has not been saved for this destination.</orange>");
                        return;
                    }
                    travel.savedSpawn(player, kind, choice, point, stillAllowed,
                            (owner, operation, lease) -> store.admit(key, found, owner, operation, lease));
                }, () -> reads.remove(id, request)));
    }

    @Override public void firstSpawn(Player player, RegionalSettings.Destination choice) {
        go(player, "FIRSTSPAWN", choice, () -> true);
    }

    @Override public CompletionStage<Optional<RegionalSpawnCommands.Edit>> prepare(
            Player player, RegionalSettings.Destination choice, boolean first) {
        UUID id = player.getUniqueId();
        Object stamp = stamp(player);
        FencedPlayerWrite lease = ownership.authority(id).orElse(null);
        if (!sessionCurrent(id, stamp) || !editable(choice, lease)) return CompletableFuture.completedFuture(Optional.empty());

        Location at = player.getLocation();
        World world = at.getWorld();
        if (!matchesWorld(world, choice) || at.getY() != Math.rint(at.getY()) || !safe(at))
            return CompletableFuture.completedFuture(Optional.empty());
        var point = new RegionalSettings.Point(choice.world(), at.getX(), at.getY(), at.getZ(),
                at.getYaw() % 360, Math.clamp(at.getPitch(), -90, 90));
        long boundary = api.regions().activeBoundaryRevision(choice.world());
        return locate(choice, point, boundary).thenCompose(valid -> {
            if (!valid || !current(id, stamp, lease, choice, boundary)) return CompletableFuture.completedFuture(Optional.empty());
            return writes.submit(id, () -> {
                long expected = store.find(key(choice, first)).map(RegionalSpawnStore.Spawn::revision).orElse(0L);
                if (!current(id, stamp, lease, choice, boundary)) return Optional.empty();
                return Optional.of(new RegionalSpawnCommands.Edit(choice, first, point, lease, expected, UUID.randomUUID(), boundary));
            });
        });
    }

    @Override public CompletionStage<Boolean> save(Player player, RegionalSpawnCommands.Edit edit, BooleanSupplier ownerGuard) {
        UUID id = player.getUniqueId();
        Object stamp = session.apply(id);
        var choice = edit.destination();
        World world = player.getWorld();
        long configRevision = configs.revision();
        BooleanSupplier stillCurrent = () -> configs.revision() == configRevision
                && current(id, stamp, edit.authority(), choice, edit.boundaryRevision());
        if (!stillCurrent.getAsBoolean() || !ownerGuard.getAsBoolean() || !matchesWorld(world, choice)
                || !choice.world().equals(edit.point().worldId())) return CompletableFuture.completedFuture(false);

        var at = new Location(world, edit.point().x(), edit.point().y(), edit.point().z(),
                edit.point().yaw(), edit.point().pitch());
        var rechecked = new CompletableFuture<Boolean>();
        locate(choice, edit.point(), edit.boundaryRevision()).whenComplete((valid, failure) -> {
            if (failure != null) rechecked.completeExceptionally(failure);
            else if (!valid || !stillCurrent.getAsBoolean()) rechecked.complete(false);
            else scheduler.runRegion(at, () -> {
                try {
                    if (!safe(at)) {
                        rechecked.complete(false);
                        return;
                    }
                    scheduler.runEntity(player, () -> {
                        try {
                            if (!stillCurrent.getAsBoolean() || !ownerGuard.getAsBoolean()) {
                                rechecked.complete(false);
                                return;
                            }
                            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                            var change = new RegionalSpawnStore.Edit(edit.operationId(), id, key(choice, edit.first()),
                                    edit.expectedRevision(), edit.point());
                            writes.submit(id, () -> store.save(change, edit.authority(),
                                            () -> System.nanoTime() - deadline < 0 && stillCurrent.getAsBoolean()))
                                    .whenComplete((applied, error) -> {
                                        if (error == null) rechecked.complete(applied);
                                        else rechecked.completeExceptionally(error);
                                    });
                        } catch (RuntimeException problem) { rechecked.completeExceptionally(problem); }
                    }, () -> rechecked.complete(false));
                } catch (RuntimeException problem) { rechecked.completeExceptionally(problem); }
            }, () -> rechecked.complete(false));
        });
        return rechecked;
    }

    private CompletionStage<Boolean> locate(RegionalSettings.Destination choice, RegionalSettings.Point point, long boundary) {
        return RegionalStages.read(() -> api.regions().regionFor(RegionalTravel.logical(point)))
                .thenApply(region -> region.filter(found -> found.id().equals(choice.region())).isPresent()
                        && api.regions().activeBoundaryRevision(choice.world()) == boundary);
    }

    private boolean safe(Location at) {
        World world = at.getWorld();
        return safety.safe(at, SafetyValidator.Dimensions.STANDING, (x, z) -> scheduler.ownsChunk(world, x, z));
    }

    private boolean matchesWorld(World world, RegionalSettings.Destination choice) {
        return world != null && world.getEnvironment() == World.Environment.NORMAL
                && world.getName().equals(settings.worlds().get(choice.world()));
    }

    private boolean configured(RegionalSettings.Destination choice) {
        return choice != null && choice.equals(settings.destinations().get(choice.id()));
    }

    private boolean editable(RegionalSettings.Destination choice, FencedPlayerWrite lease) {
        return configured(choice) && lease != null && settings.serverId().equals(lease.serverId())
                && choice.region().equals(lease.regionId()) && settings.servedRegions().contains(choice.region());
    }

    private boolean sessionCurrent(UUID id, Object stamp) {
        return !closed && stamp != null && stamp.equals(session.apply(id));
    }

    private boolean current(UUID id, Object stamp, FencedPlayerWrite lease, RegionalSettings.Destination choice, long boundary) {
        return sessionCurrent(id, stamp) && editable(choice, lease) && ownership.authority(id).filter(lease::equals).isPresent()
                && api.regions().activeBoundaryRevision(choice.world()) == boundary;
    }

    private static RegionalSpawnStore.Key key(RegionalSettings.Destination choice, boolean first) {
        return new RegionalSpawnStore.Key(choice.id(), first);
    }

    Object stamp(UUID player) { return closed ? null : session.apply(player); }

    /** Command entry runs on the player owner and can adopt a just-restored worker session. */
    Object stamp(Player player) {
        UUID id = player.getUniqueId();
        Object active = stamp(id);
        if (active != null || closed) return active;
        activateSession.accept(player);
        return stamp(id);
    }

    void retire(UUID player) { reads.remove(player); }

    @Override public void close() {
        closed = true;
        reads.clear();
    }
}

