package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.DravoraMultiRegionApi;
import com.dravora.multiregion.api.model.LogicalLocation;
import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravora.multiregion.api.teleport.ResolvedTeleport;
import com.dravora.multiregion.api.teleport.TeleportResult;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.teleport.SafetyValidator;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/** Entity-owned admission/countdowns; only immutable values cross database/API callbacks. */
final class RegionalTravel implements AutoCloseable {
    private static final Set<String> SAVED_SPAWN_COMMANDS = Set.of("SPAWN", "FIRSTSPAWN", "HUB", "SERVER");
    @FunctionalInterface interface SavedSubmission { boolean submit(UUID player,UUID operation,FencedPlayerWrite authority); }
    interface NetworkRtpSearch {
        boolean available();
        CompletionStage<Optional<LogicalLocation>> find(RegionalSettings.Destination choice, UUID operation);
    }
    private final DravoraMultiRegionApi api;
    private final RegionalSettings settings;
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final RegionalLedger ledger;
    private final PlayerWriteQueue writes;
    private final NetworkRtpSearch networkRtp;
    private final Predicate<Player> blockedTravel;
    private final SafetyValidator safety = new SafetyValidator();
    private final Map<String, String> logicalWorlds;
    private final ConcurrentMap<UUID, Pending> active = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, BackPoint> previous = new ConcurrentHashMap<>();
    private final Semaphore admission = new Semaphore(64);
    private volatile boolean closed;
    /** Bukkit Location retains a weak World reference. Keep only stable values
     * across countdown/database callbacks, including world unload or replacement. */
    private record Origin(UUID world, double x, double y, double z) {
        static Origin capture(Location location) {
            if (location == null || location.getWorld() == null || !Double.isFinite(location.getX())
                    || !Double.isFinite(location.getY()) || !Double.isFinite(location.getZ()))
                throw new IllegalArgumentException("Player location unavailable");
            return new Origin(Objects.requireNonNull(location.getWorld().getUID()),location.getX(),location.getY(),location.getZ());
        }
    }
    private record BackPoint(FencedPlayerWrite authority, UUID physicalWorld, LogicalLocation location) { }
    private record Countdown(int delay, String display) { }
    private static final class Pending {
        final UUID id = UUID.randomUUID(); final Player actor; final UUID player; final String kind;
        final RegionalSettings.Destination choice; final Origin origin; final FencedPlayerWrite authority;
        final Countdown countdown;
        final long revision, expires; final AtomicBoolean polling = new AtomicBoolean(); volatile boolean sent, awaiting;
        java.util.function.Supplier<Boolean> storageGuard=()->true;
        java.util.function.BooleanSupplier ownerGuard=()->true;
        SavedSubmission submission;
        Supplier<CompletionStage<TeleportResult>> networkMove;
        Supplier<CompletionStage<Boolean>> finalReview;
        CompletableFuture<Boolean> visitResult;
        BackPoint departure;
        Pending(Player actor, String kind, RegionalSettings.Destination choice, FencedPlayerWrite authority,
                long revision, int timeout, Countdown countdown) {
            this.actor = actor; this.player = actor.getUniqueId(); this.kind = kind; this.choice = choice; this.authority = authority;
            this.origin = Origin.capture(actor.getLocation()); this.revision = revision; this.countdown = countdown;
            expires = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeout + countdown.delay());
        }
    }
    RegionalTravel(DravoraMultiRegionApi api, RegionalSettings settings, ConfigurationManager configs, PlatformScheduler scheduler,
                   MessageService messages, RegionalLedger ledger, PlayerWriteQueue writes) {
        this(api, settings, configs, scheduler, messages, ledger, writes, null);
    }
    RegionalTravel(DravoraMultiRegionApi api, RegionalSettings settings, ConfigurationManager configs, PlatformScheduler scheduler,
                   MessageService messages, RegionalLedger ledger, PlayerWriteQueue writes, NetworkRtpSearch networkRtp) {
        this(api, settings, configs, scheduler, messages, ledger, writes, networkRtp, player -> false);
    }
    RegionalTravel(DravoraMultiRegionApi api, RegionalSettings settings, ConfigurationManager configs, PlatformScheduler scheduler,
                   MessageService messages, RegionalLedger ledger, PlayerWriteQueue writes, NetworkRtpSearch networkRtp,
                   Predicate<Player> blockedTravel) {
        this.api = api; this.settings = settings; this.configs = configs; this.scheduler = scheduler; this.messages = messages; this.ledger = ledger; this.writes = writes;
        this.networkRtp = networkRtp;
        this.blockedTravel = blockedTravel;
        var worlds = new HashMap<String, String>();
        settings.worlds().forEach((logical, physical) -> worlds.put(physical, logical));
        logicalWorlds = Map.copyOf(worlds);
    }
    void choose(Player player, String kind, RegionalSettings.Destination choice) {
        start(player, kind, choice, kind.equals("RTP") ? null : logical(choice.spawn()), () -> true, () -> true, null, null);
    }
    void tpa(Player player, RegionalSettings.Point point, String region, boolean here, BooleanSupplier targetValid) {
        startTpa(player, logical(point), region, here, targetValid, null, null);
    }
    void guardedTpa(Player player, RegionalSettings.Point point, String region, BooleanSupplier targetValid,
                    Supplier<CompletionStage<Boolean>> finalReview) {
        startTpa(player, logical(point), region, false, targetValid, null, Objects.requireNonNull(finalReview));
    }
    void networkTpa(Player player, LogicalLocation initial, String region, boolean here, BooleanSupplier targetValid,
                    Supplier<CompletionStage<TeleportResult>> dispatch) {
        startTpa(player, initial, region, here, targetValid, Objects.requireNonNull(dispatch), null);
    }
    private void startTpa(Player player, LogicalLocation initial, String region, boolean here, BooleanSupplier targetValid,
                          Supplier<CompletionStage<TeleportResult>> dispatch, Supplier<CompletionStage<Boolean>> finalReview) {
        if (!targetValid.getAsBoolean()) {
            say(player, "tpa-unavailable", "<red>The destination player is no longer available.</red>");
            return;
        }
        var choice = new RegionalSettings.Destination("tpa", region, "Player", "ENDER_PEARL", "", point(initial), initial.worldId(), 0, 0, 0, 0, 0, 0, false);
        start(player, here ? "TPAHERE" : "TPA", choice, initial, () -> true, targetValid, null, dispatch, null, finalReview);
    }
    void home(Player player,RegionalSettings.Point point,java.util.function.Supplier<Boolean> storageGuard,java.util.function.BooleanSupplier ownerGuard) {
        saved(player,"HOME",point,storageGuard,ownerGuard);
    }
    void warp(Player player,RegionalSettings.Point point,java.util.function.BooleanSupplier ownerGuard,SavedSubmission submission) {
        saved(player,"WARP",point,()->true,ownerGuard,submission);
    }
    void hubWarp(Player player, RegionalSettings.Point point, BooleanSupplier ownerGuard, SavedSubmission submission) {
        saved(player, "HUB", point, () -> true, ownerGuard, submission);
    }
    void savedSpawn(Player player, String kind, RegionalSettings.Destination configured, RegionalSettings.Point selected,
                    BooleanSupplier ownerGuard, SavedSubmission submission) {
        if (!SAVED_SPAWN_COMMANDS.contains(kind)) throw new IllegalArgumentException("Unknown spawn travel command");
        Objects.requireNonNull(ownerGuard, "Spawn travel must recheck its command and destination");
        Objects.requireNonNull(submission, "Spawn travel must verify the reviewed storage snapshot");
        if (configured == null || selected == null || !configured.equals(settings.destinations().get(configured.id()))
                || !configured.world().equals(selected.worldId()) || !ownerGuard.getAsBoolean()) {
            say(player, "spawn-unavailable", "<red>The configured spawn is unavailable or has changed. Run the command again.</red>");
            return;
        }
        // The card supplies world, region and permission. Storage supplies coordinates only.
        start(player, kind, configured, logical(selected), () -> true, ownerGuard, submission, null, null, null);
    }
    boolean canMove(Player player, String command) {
        return localAuthority(player, command.toUpperCase(Locale.ROOT)).isPresent();
    }
    void moveLocal(Player player, String command, Location destination) {
        String kind = command.toUpperCase(Locale.ROOT);
        var authority = localAuthority(player, kind);
        if (authority.isEmpty()) return;
        try {
            var target = localPoint(destination);
            if (target != null) {
                startLocal(player, kind, target, authority.get());
                return;
            }
        } catch (IllegalArgumentException unavailable) {
            // The mapped world or coordinates changed before they could be read.
        }
        say(player, "movement-unavailable", "<red>This command needs an available, managed Overworld on this worker.</red>");
    }
    /** An entity-owner snapshot for the staff desk. The SDK still validates the landing. */
    LogicalLocation caseVisitPoint(Player subject) {
        try { return localPoint(subject.getLocation()); }
        catch (IllegalArgumentException unavailable) { return null; }
    }
    CompletableFuture<Boolean> caseVisit(Player viewer, LogicalLocation target, BooleanSupplier ownerGuard,
                                         Supplier<CompletionStage<Boolean>> finalReview) {
        var result = new CompletableFuture<Boolean>();
        var authority = localAuthority(viewer, "CASE_VISIT");
        if (authority.isEmpty() || !ownerGuard.getAsBoolean()) {
            result.complete(false);
            return result;
        }
        var choice = new RegionalSettings.Destination("case-visit", authority.get().regionId(), "Case visit",
                "PLAYER_HEAD", "", point(target), target.worldId(), 0, 0, 0, 0, 0, 0, false);
        start(viewer, "CASE_VISIT", choice, target, () -> true, ownerGuard, null, null,
                authority.get(), Objects.requireNonNull(finalReview), result);
        return result;
    }
    void back(Player player) {
        var authority = localAuthority(player, "BACK");
        if (authority.isEmpty()) return;
        UUID id = player.getUniqueId();
        BackPoint origin = previous.get(id);
        if (origin == null || !sameSession(origin.authority(), authority.get())) {
            if (origin != null) previous.remove(id, origin);
            say(player, "back-no-local-history", "<muted>No return point is available. /back follows a successful journey on this worker during your current login.</muted>");
            return;
        }
        startLocal(player, "BACK", origin.location(), authority.get());
    }
    private Optional<FencedPlayerWrite> localAuthority(Player player, String kind) {
        if (blockedTravel.test(player)) {
            messages.send(player, "moderation.freeze-travel");
            return Optional.empty();
        }
        var authority = api.authority().currentWrite(player.getUniqueId()).filter(owner -> owner.serverId().equals(settings.serverId()));
        if (closed || authority.isEmpty() || !permitted(player, kind, "")) {
            say(player, "unavailable", "<red>This action is unavailable while your session or permissions are changing.</red>");
            return Optional.empty();
        }
        return authority;
    }
    private void startLocal(Player player, String kind, LogicalLocation target, FencedPlayerWrite authority) {
        var choice = new RegionalSettings.Destination(kind.toLowerCase(Locale.ROOT), authority.regionId(), kind,
                "ENDER_PEARL", "", point(target), target.worldId(), 0, 0, 0, 0, 0, 0, false);
        start(player, kind, choice, target, () -> true, () -> true, null, null, authority, null);
    }
    private LogicalLocation localPoint(Location location) {
        World world = location.getWorld();
        // Older SDKs only expose their managed Overworld. Never guess a folder from a dimension name.
        if (world == null || world.getEnvironment() != World.Environment.NORMAL) return null;
        String logical = logicalWorlds.get(world.getName());
        if (logical == null) return null;
        return new LogicalLocation(logical, location.getX(), location.getY(), location.getZ(), location.getYaw(), location.getPitch());
    }
    private static boolean sameSession(FencedPlayerWrite first, FencedPlayerWrite second) {
        return first.sessionId().equals(second.sessionId()) && first.serverId().equals(second.serverId())
                && first.regionId().equals(second.regionId()) && first.fencingToken() == second.fencingToken();
    }
    private void saved(Player player,String kind,RegionalSettings.Point point,java.util.function.Supplier<Boolean> storageGuard,java.util.function.BooleanSupplier ownerGuard) {
        saved(player,kind,point,storageGuard,ownerGuard,null);
    }
    private void saved(Player player,String kind,RegionalSettings.Point point,java.util.function.Supplier<Boolean> storageGuard,java.util.function.BooleanSupplier ownerGuard,SavedSubmission submission) {
        RegionalStages.read(()->api.regions().regionFor(logical(point))).whenComplete((region,error)->scheduler.runEntity(player,()->{
            if(error!=null||region.isEmpty()||!ownerGuard.getAsBoolean()){say(player,"unavailable","<red>This destination is unavailable or changed. Reopen its menu.</red>");return;}
            var choice=new RegionalSettings.Destination(kind.toLowerCase(Locale.ROOT),region.get().id(),kind,kind.equals("HOME")?"CYAN_BED":"ENDER_PEARL","",point,point.worldId(),0,0,0,0,0,0,false);
            start(player,kind,choice,logical(point),storageGuard,ownerGuard,submission,null);
        },()->{}));
    }
    private void start(Player player, String kind, RegionalSettings.Destination choice, LogicalLocation point,
                       Supplier<Boolean> storageGuard, BooleanSupplier ownerGuard, SavedSubmission submission,
                       Supplier<CompletionStage<TeleportResult>> networkMove) {
        start(player, kind, choice, point, storageGuard, ownerGuard, submission, networkMove, null, null);
    }
    private void start(Player player, String kind, RegionalSettings.Destination choice, LogicalLocation point,
                       Supplier<Boolean> storageGuard, BooleanSupplier ownerGuard, SavedSubmission submission,
                       Supplier<CompletionStage<TeleportResult>> networkMove, FencedPlayerWrite expected,
                       Supplier<CompletionStage<Boolean>> finalReview) {
        start(player, kind, choice, point, storageGuard, ownerGuard, submission, networkMove, expected, finalReview, null);
    }
    private void start(Player player, String kind, RegionalSettings.Destination choice, LogicalLocation point,
                       Supplier<Boolean> storageGuard, BooleanSupplier ownerGuard, SavedSubmission submission,
                       Supplier<CompletionStage<TeleportResult>> networkMove, FencedPlayerWrite expected,
                       Supplier<CompletionStage<Boolean>> finalReview, CompletableFuture<Boolean> visitResult) {
        if (blockedTravel.test(player)) {
            completeVisit(visitResult, false);
            messages.send(player, "moderation.freeze-travel");
            return;
        }
        var authority = api.authority().currentWrite(player.getUniqueId());
        if (closed || authority.isEmpty() || !authority.get().serverId().equals(settings.serverId())
                || expected != null && !expected.equals(authority.get()) || !permitted(player, kind, choice.permission())) {
            completeVisit(visitResult, false);
            say(player, "unavailable", "<red>This action is unavailable while your session or permissions are changing.</red>"); return;
        }
        if (kind.equals("RTP") && (!choice.rtp() || networkRtp != null && !networkRtpAvailable())) {
            say(player, "unavailable", "<red>That region is not accepting random teleports right now.</red>");
            return;
        }
        if (active.containsKey(player.getUniqueId()) || !admission.tryAcquire()) {
            completeVisit(visitResult, false);
            say(player, "busy", "<muted>A journey is already in progress. Please wait.</muted>");
            return;
        }
        final Pending pending;
        try { pending = new Pending(player, kind, choice, authority.get(), configs.revision(), settings.timeoutSeconds(), countdownFor(kind)); }
        catch (RuntimeException unavailable) {
            admission.release();
            completeVisit(visitResult, false);
            say(player, "unavailable", "<red>Your location is unavailable. Please try again later.</red>");
            return;
        }
        pending.storageGuard=storageGuard;pending.ownerGuard=ownerGuard;
        pending.submission=submission;
        pending.networkMove = networkMove;
        pending.finalReview = finalReview;
        pending.visitResult = visitResult;
        if (active.putIfAbsent(pending.player, pending) != null) {
            admission.release();
            completeVisit(visitResult, false);
            return;
        }
        if (closed) { finish(pending); return; }
        writes.submit(pending.player, () -> {
            if (!live(pending)) throw new CancellationException();
            current(pending);
            if (networkRtp(pending)) {
                return ledger.begin(pending.player, pending.id, pending.authority, kind, choice.region(), choice.id(),
                        settings.cooldownSeconds(), settings.timeoutSeconds(), true);
            }
            return ledger.begin(pending.player, pending.id, pending.authority, kind, choice.region(), choice.id(), settings.cooldownSeconds(), settings.timeoutSeconds());
        }).whenComplete((accepted, error) -> scheduler.runEntity(player, () -> {
            if (!live(pending)) return;
            if (error != null) { finish(pending); say(player, "storage", "<red>Travel is temporarily unavailable. Please try again later.</red>"); return; }
            if (!Boolean.TRUE.equals(accepted)) { finish(pending); say(player, "cooldown", "<muted>Your RTP is cooling down. Please wait before trying again.</muted>"); return; }
            if (!allowed(pending)) { cancel(pending); return; }
            if (point == null) {
                say(player, "searching", "<aqua>Finding a safe place in your chosen region…</aqua>");
                if (networkRtp(pending)) findNetworkLocation(pending);
                else pending.awaiting = true;
            }
            else countdown(pending, point, pending.countdown.delay());
        }, () -> finish(pending)));
    }
    private Countdown countdownFor(String kind) {
        if (kind.equals("CASE_VISIT")) return new Countdown(0, "NONE");
        String path = switch (kind) {
            case "HUB" -> RegionalHubCommands.CONFIG;
            case "SPAWN", "FIRSTSPAWN" -> "modules/spawn/config.yml";
            default -> null;
        };
        if (path == null) return new Countdown(settings.delaySeconds(), settings.display());
        var config = configs.file(path);
        int delay = config.getInt("teleport.delay-seconds", -1);
        String display = config.getString("teleport.countdown-display", "INHERIT").toUpperCase(Locale.ROOT);
        return new Countdown(delay < 0 ? settings.delaySeconds() : Math.min(300, delay), switch (display) {
            case "TITLE", "ACTION_BAR", "CHAT", "NONE" -> display;
            default -> settings.display();
        });
    }
    private void findNetworkLocation(Pending pending) {
        long deadline = pending.expires - TimeUnit.SECONDS.toNanos(pending.countdown.delay());
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0 || !networkRtpAvailable()) {
            noNetworkLocation(pending);
            return;
        }
        RegionalStages.read(() -> networkRtp.find(pending.choice, pending.id), remaining, TimeUnit.NANOSECONDS)
                .whenComplete((found, error) -> scheduler.runEntity(pending.actor, () -> {
                    if (!live(pending)) return;
                    if (!allowed(pending)) { cancel(pending); return; }
                    if (error != null || found.isEmpty() || System.nanoTime() - deadline >= 0) {
                        noNetworkLocation(pending);
                        return;
                    }
                    var landing = found.get();
                    if (!reviewed(pending, landing) || landing.y() != Math.rint(landing.y())) {
                        reject(pending, "unavailable", "<red>The destination worker returned a location outside the reviewed profile.</red>");
                        return;
                    }
                    countdown(pending, landing, pending.countdown.delay());
                }, () -> finish(pending)));
    }
    private void noNetworkLocation(Pending pending) {
        reject(pending, "no-location", "<red>No safe location was found. Check the region's RTP range and pregenerated terrain.</red>");
    }
    private boolean networkRtpAvailable() {
        try { return networkRtp.available(); }
        catch (RuntimeException unavailable) { return false; }
    }
    private boolean networkRtp(Pending pending) {
        return networkRtp != null && pending.kind.equals("RTP");
    }
    private void abandonNetworkRtp(Pending pending, String state) {
        writes.submit(pending.player, () -> {
            current(pending);
            ledger.abandonNetworkRtp(pending.player, pending.id, pending.authority, state);
            return null;
        });
    }
    private void reject(Pending pending, String key, String fallback) {
        if (!finish(pending)) return;
        if (networkRtp(pending)) abandonNetworkRtp(pending, "REJECTED");
        say(pending.actor, key, fallback);
    }
    void poll() {
        if (networkRtp != null) return; // API 1.5 uses the region worker's search, never the legacy SQL claim queue.
        active.values().forEach(pending -> {
            if (pending.sent || !pending.awaiting || !pending.polling.compareAndSet(false, true)) return;
            writes.submit(pending.player, () -> ledger.read(pending.id)).whenComplete((job, failure) ->
                    scheduler.runEntity(pending.actor, () -> {
                        try {
                            if (!live(pending) || !pending.awaiting) return;
                            if (!allowed(pending)) { cancel(pending); return; }
                            if (failure != null || System.nanoTime() - pending.expires >= 0 || job.isEmpty()
                                    || job.get().state().equals("NO_LOCATION")) {
                                finish(pending); say(pending.actor, "no-location", "<red>No safe location was found. Check the region's RTP range and pregenerated terrain.</red>"); return;
                            }
                            if (job.get().state().equals("READY") && job.get().point() != null) {
                                pending.awaiting = false; countdown(pending, logical(job.get().point()), pending.countdown.delay());
                            }
                        } finally { pending.polling.set(false); }
                    }, () -> { pending.polling.set(false); finish(pending); }));
        });
    }
    private void countdown(Pending pending, LogicalLocation point, int seconds) {
        if (!allowed(pending)) { cancel(pending); return; }
        if (seconds == 0) { validate(pending, point); return; }
        var values = Map.<String, Object>of("seconds", seconds);
        switch (pending.countdown.display()) {
            case "TITLE" -> pending.actor.sendTitle(messages.legacy("<lime><bold>ᴛᴇʟᴇᴘᴏʀᴛɪɴɢ · <seconds></bold></lime>", values), messages.legacy("<aqua>Stand still · Your journey starts soon</aqua>", Map.of()), 0, 25, 5);
            case "ACTION_BAR" -> messages.actionBar(pending.actor, "<aqua>Teleporting in <seconds>s · Stand still</aqua>", values);
            case "CHAT" -> messages.sendRaw(pending.actor, "<aqua>Teleporting in <seconds>s · Stand still</aqua>", values);
            default -> { }
        }
        messages.sound(pending.actor, "teleport-countdown", .45f, 1.5f);
        scheduler.runLaterEntity(pending.actor, () -> countdown(pending, point, seconds - 1), () -> finish(pending), 20);
    }
    private boolean reviewed(Pending pending, LogicalLocation point) {
        var choice = pending.choice;
        return point.worldId().equals(choice.world()) && (!pending.kind.equals("RTP") || point.x() >= choice.minX() && point.x() < choice.maxX() + 1.0
                && point.z() >= choice.minZ() && point.z() < choice.maxZ() + 1.0 && point.y() >= choice.minY() && point.y() <= choice.maxY());
    }
    private void validate(Pending pending, LogicalLocation logical) {
        if (logical.y() != Math.rint(logical.y())) {
            reject(pending, "unsupported-surface", "<red>That surface is not supported yet. Choose another destination or stand on a solid block.</red>");
            return;
        }
        if (!reviewed(pending, logical)) {
            reject(pending, "unavailable", "<red>The destination worker returned a location outside the reviewed profile.</red>");
            return;
        }
        RegionalStages.read(() -> api.regions().regionFor(logical)).thenCombine(RegionalStages.read(() -> api.regions().serverFor(logical.chunk())), (region, server) ->
                region.isPresent() && region.get().id().equals(pending.choice.region()) && region.get().worldId().equals(logical.worldId()) && region.get().status().acceptsNewPlayers()
                        && server.isPresent() && server.get().regionId().equals(pending.choice.region()) && server.get().acceptsNewPlayers()
                        && (!localMovement(pending.kind) && pending.finalReview == null
                                || server.get().id().equals(pending.authority.serverId())))
                .whenComplete((valid, failure) -> scheduler.runEntity(pending.actor, () -> {
                    if (!allowed(pending)) { cancel(pending); return; }
                    if (failure != null || !Boolean.TRUE.equals(valid)) {
                        if (localMovement(pending.kind) || pending.finalReview != null)
                            reject(pending, "movement-boundary", "<red>This command can only move you within this worker's managed region.</red>");
                        else reject(pending, "unavailable", "<red>That region is not accepting this destination.</red>");
                        return;
                    }
                    writes.submit(pending.player, () -> {
                        if (!live(pending)) throw new CancellationException();
                        current(pending);
                        if(pending.submission!=null){if(!pending.submission.submit(pending.player,pending.id,pending.authority))throw new SavedDestinationChanged();}
                        else {
                            if (!pending.storageGuard.get()) throw new SavedDestinationChanged();
                            if (networkRtp(pending)) ledger.submitNetworkRtp(pending.player, pending.id, pending.authority, point(logical));
                            else ledger.state(pending.player,pending.id,pending.authority,"READY","SUBMITTED");
                        }
                        return null;
                    })
                            .whenComplete((ignored, error) -> scheduler.runEntity(pending.actor, () -> {
                                if (!allowed(pending)) {
                                    cancel(pending);
                                    rejectConfirmedUndispatched(pending, error);
                                    return;
                                }
                                if (error != null) {
                                    finish(pending);
                                    if (changedDestination(error)) sayChangedDestination(pending);
                                    else say(pending.actor, "storage", "<red>Travel paused because its durable record could not be saved.</red>");
                                    return;
                                }
                                reviewAndDispatch(pending, logical);
                            }, () -> {
                                finish(pending);
                                rejectConfirmedUndispatched(pending, error);
                            }));
                }, () -> finish(pending)));
    }
    private void sayChangedDestination(Pending pending) {
        switch (pending.kind) {
            case "HUB" -> say(pending.actor, "hub-destination-changed", "<red>The hub destination changed during your countdown. Run /hub again.</red>");
            case "SPAWN", "FIRSTSPAWN", "SERVER" ->
                    say(pending.actor, "spawn-destination-changed", "<red>The spawn destination changed during your countdown. Run the command again.</red>");
            default -> say(pending.actor, pending.kind.equals("HOME") ? "home-changed" : "warp-changed",
                    "<red>This destination changed. Reopen its menu and choose it again.</red>");
        }
    }
    private void reviewAndDispatch(Pending pending, LogicalLocation logical) {
        if (pending.finalReview == null) {
            dispatch(pending, logical);
            return;
        }
        RegionalStages.read(pending.finalReview).whenComplete((reviewed, failure) -> scheduler.runEntity(pending.actor, () -> {
            if (!allowed(pending)) {
                cancel(pending);
                rejectUndispatchedReceipt(pending);
            } else if (failure != null || !Boolean.TRUE.equals(reviewed)) {
                if (pending.kind.equals("CASE_VISIT")) {
                    reject(pending, "case-visit-unavailable", "<red>The reported player moved or is unavailable for a visit.</red>");
                } else {
                    reject(pending, "tpa-unavailable", "<red>The destination player's consent could not be confirmed.</red>");
                }
                rejectUndispatchedReceipt(pending);
            } else {
                dispatch(pending, logical);
            }
        }, () -> {
            finish(pending);
            rejectUndispatchedReceipt(pending);
        }));
    }
    private void rejectConfirmedUndispatched(Pending pending, Throwable error) {
        if (error == null) rejectUndispatchedReceipt(pending);
    }
    private void rejectUndispatchedReceipt(Pending pending) {
        if (closed || pending.sent) return;
        // This callback runs only before any SDK call. The durable receipt must not represent a possible arrival.
        writes.submit(pending.player, () -> {
            current(pending);
            ledger.state(pending.player, pending.id, pending.authority, "SUBMITTED", "REJECTED");
            return null;
        });
    }
    private void dispatch(Pending pending, LogicalLocation logical) {
        if (!allowed(pending)) {
            cancel(pending);
            rejectUndispatchedReceipt(pending);
            return;
        }
        pending.departure = captureDeparture(pending);
        pending.sent = true;
        final CompletionStage<TeleportResult> request;
        try {
            request = Objects.requireNonNull(pending.networkMove == null
                    ? api.teleports().requestResolved(pending.player, new ResolvedTeleport(logical, "essentialsdx",
                            "ESSENTIALSDX_" + pending.kind, true, Map.of("operationId", pending.id.toString())))
                    : pending.networkMove.get());
        } catch (RuntimeException thrown) {
            settle(pending, null, thrown);
            return;
        }
        request.whenComplete((result, thrown) -> settle(pending, result, thrown));
    }
    private BackPoint captureDeparture(Pending pending) {
        try {
            var departure = pending.actor.getLocation();
            var target = localPoint(departure);
            if (target == null || target.y() != Math.rint(target.y())) return null;
            World world = departure.getWorld();
            if (!safety.safe(departure, SafetyValidator.Dimensions.STANDING,
                    (x, z) -> scheduler.ownsChunk(world, x, z))) return null;
            return new BackPoint(pending.authority, world.getUID(), target);
        } catch (RuntimeException unavailable) {
            return null; // An unrecordable return point cannot block an otherwise valid trip.
        }
    }
    private void rememberDeparture(Pending pending) {
        var departure = pending.departure;
        if (departure == null || !live(pending) || !pending.actor.isOnline()) return;
        try {
            current(pending);
            var arrived = pending.actor.getLocation();
            var world = arrived.getWorld();
            if (world == null) return;
            var from = departure.location();
            boolean samePosition = departure.physicalWorld().equals(world.getUID())
                    && Math.abs(from.x() - arrived.getX()) < 0.001 && Math.abs(from.y() - arrived.getY()) < 0.001
                    && Math.abs(from.z() - arrived.getZ()) < 0.001;
            if (samePosition) return;
            previous.put(pending.player, departure);
            if (!live(pending)) previous.remove(pending.player, departure);
        } catch (RuntimeException retired) {
            // Never carry an old session's history over to a replacement.
        }
    }
    private void settle(Pending pending, TeleportResult result, Throwable failure) {
        if (closed) return; // A late result can still settle the receipt while its original fence is current.
        if (failure != null || result == null) {
            finish(pending);
            scheduler.runEntity(pending.actor, () -> say(pending.actor, "audit-pending", "<orange>The travel result needs storage review. No automatic retry will run.</orange>"), () -> { });
            return; // An exceptional reply is ambiguous, not proof of rejection.
        }
        // TRANSFER_STARTED is durable handoff admission, never proof of arrival.
        // The source is frozen here and MUST NOT write with its old authority.
        if (failure == null && result != null && result.status() == TeleportResult.Status.TRANSFER_STARTED) {
            finish(pending); scheduler.runEntity(pending.actor, () -> say(pending.actor, "handoff", "<aqua>Your regional transfer is starting…</aqua>"), () -> { }); return;
        }
        boolean complete = failure == null && result != null && result.status() == TeleportResult.Status.LOCAL_COMPLETED;
        writes.submit(pending.player, () -> { current(pending); ledger.state(pending.player, pending.id, pending.authority, "SUBMITTED", complete ? "LOCAL_COMPLETED" : "REJECTED"); return null; })
                .whenComplete((ignored, storageError) -> {
                    scheduler.runEntity(pending.actor, () -> {
                        if (complete) rememberDeparture(pending);
                        if (!finish(pending, complete)) return;
                        if (storageError != null) say(pending.actor, "audit-pending", "<orange>The travel result needs storage review. No automatic retry will run.</orange>");
                        else if (complete) { say(pending.actor, "complete", "<lime>You arrived. Enjoy your journey!</lime>"); messages.sound(pending.actor, "teleport-complete", .6f, 1.1f); }
                        else say(pending.actor, "rejected", "<red>Travel could not complete safely. Please try later.</red>");
                    }, () -> finish(pending));
                });
    }
    private void current(Pending pending) {
        if (!api.authority().currentWrite(pending.player).filter(pending.authority::equals).isPresent()) throw new IllegalStateException("Authority changed");
    }
    private static boolean localMovement(String kind) {
        return kind.equals("TOP") || kind.equals("JUMP") || kind.equals("BACK");
    }
    private boolean permitted(Player player, String kind, String destinationPermission) {
        String command = switch (kind) {
            case "TPAHERE" -> "tpa";
            case "CASE_VISIT" -> "cases";
            default -> kind.toLowerCase(Locale.ROOT);
        };
        String module = switch (kind) {
            case "TPA", "TPAHERE", "BACK" -> "teleport";
            case "TOP", "JUMP" -> "utility";
            case "HOME" -> "homes";
            case "WARP" -> "warps";
            case "FIRSTSPAWN" -> "spawn";
            case "SERVER" -> "network";
            case "CASE_VISIT" -> "moderation";
            default -> command;
        };
        return player.isOnline() && player.hasPermission("essentialsdx.command." + command)
                && (!kind.equals("CASE_VISIT") || player.hasPermission("essentialsdx.cases.teleport"))
                && (destinationPermission.isBlank() || player.hasPermission(destinationPermission))
                && configs.file(RegionalSettings.FILE).getBoolean("enabled", false)
                && (!kind.equals("HOME")||configs.file(RegionalSettings.FILE).getBoolean("features.shared-homes",false))
                && (!kind.equals("WARP")||configs.file(RegionalSettings.FILE).getBoolean("features.shared-warps",false))
                && configs.file("modules/" + module + "/config.yml").getBoolean("enabled", true)
                && configs.file("modules/" + module + "/config.yml").getBoolean("commands." + (kind.equals("TPAHERE") ? "tpahere" : command), true);
    }
    private boolean allowed(Pending pending) {
        try { return live(pending) && !pending.sent && !blockedTravel.test(pending.actor) && pending.ownerGuard.getAsBoolean() && System.nanoTime() - pending.expires < 0 && pending.revision == configs.revision() && permitted(pending.actor, pending.kind, pending.choice.permission())
                && api.authority().currentWrite(pending.player).filter(pending.authority::equals).isPresent()
                && !moved(pending.origin, pending.actor.getLocation()); }
        catch (RuntimeException retiredOrUnavailable) { return false; }
    }
    private boolean live(Pending pending) { return !closed && active.get(pending.player) == pending; }
    private static final class SavedDestinationChanged extends RuntimeException { private static final long serialVersionUID=1L; }
    private static boolean changedDestination(Throwable failure){for(var cause=failure;cause!=null;cause=cause.getCause())if(cause instanceof SavedDestinationChanged)return true;return false;}
    private static boolean moved(Origin origin, Location now) {
        return now == null || now.getWorld() == null || !origin.world().equals(now.getWorld().getUID())
                || !Double.isFinite(now.getX()) || !Double.isFinite(now.getY()) || !Double.isFinite(now.getZ())
                || Math.abs(origin.y() - now.getY()) > .1
                || Math.pow(origin.x() - now.getX(), 2) + Math.pow(origin.z() - now.getZ(), 2) > .01;
    }
    void cancel(Player player) {
        var pending = active.get(player.getUniqueId());
        if (pending != null) cancel(pending);
    }
    void cancelForRestriction(Player player) {
        var pending = active.get(player.getUniqueId());
        if (pending != null && pending.actor == player) cancel(pending);
    }
    private void cancel(Pending pending) {
        if (pending.sent || !finish(pending)) return;
        if (networkRtp(pending)) abandonNetworkRtp(pending, "CANCELLED");
        if (blockedTravel.test(pending.actor)) messages.send(pending.actor, "moderation.freeze-travel-cancelled");
        else say(pending.actor, "cancelled", "<muted>Journey cancelled. Stand still next time.</muted>");
    }
    void retire(UUID player) {
        previous.remove(player);
        var pending = active.get(player);
        if (pending != null) finish(pending);
    }
    void onMove(Player player, Location destination) {
        var pending=active.get(player.getUniqueId());if(pending==null||pending.sent)return;
        try { if(moved(pending.origin,destination))cancel(pending); }
        catch(RuntimeException retiredWorld){cancel(pending);}
    }
    private boolean finish(Pending pending) { return finish(pending, false); }
    private boolean finish(Pending pending, boolean success) {
        if (!active.remove(pending.player, pending)) return false;
        admission.release();
        completeVisit(pending.visitResult, success);
        return true;
    }
    private static void completeVisit(CompletableFuture<Boolean> result, boolean success) {
        if (result != null) result.complete(success);
    }
    private static RegionalSettings.Point point(LogicalLocation logical) {
        return new RegionalSettings.Point(logical.worldId(), logical.x(), logical.y(), logical.z(), logical.yaw(), logical.pitch());
    }
    static LogicalLocation logical(RegionalSettings.Point point) { return new LogicalLocation(point.worldId(), point.x(), point.y(), point.z(), point.yaw(), point.pitch()); }
    void say(Player player, String key, String fallback) { messages.sendRaw(player, configs.file("modules/multiregion/menu.yml").getString("messages." + key, fallback)); }
    int active() { return active.size(); }
    boolean stalled() { return active.values().stream().anyMatch(pending -> pending.sent && System.nanoTime() - pending.expires >= 0); }
    @Override public void close() { closed = true; active.values().forEach(this::finish); previous.clear(); }
}
