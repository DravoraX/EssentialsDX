package com.dravorax.essentialsdx.rtp;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.api.service.RtpService;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.teleport.CooldownService;
import com.dravorax.essentialsdx.teleport.SafetyValidator;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

public final class DefaultRtpService implements RtpService, AutoCloseable {
    private static final String COOLDOWN = "rtp";
    private static final String CONFIG = "modules/rtp/config.yml";
    private static final String WORLDS = "modules/rtp/worlds.yml";
    private final ConfigurationManager configurations;
    private final PlatformScheduler scheduler;
    private final RegionProviderRegistry regions;
    private final TeleportCoordinator teleports;
    private final CooldownService cooldowns;
    private final MessageService messages;
    private final SafetyValidator safety = new SafetyValidator();
    private final ConcurrentHashMap<UUID, Search> searches = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final RtpAdmission admission = new RtpAdmission();
    private final java.util.concurrent.ScheduledExecutorService deadlines;

    public DefaultRtpService(final ConfigurationManager configurations, final PlatformScheduler scheduler,
                             final RegionProviderRegistry regions, final TeleportCoordinator teleports,
                             final CooldownService cooldowns, final MessageService messages) {
        this(configurations, scheduler, regions, teleports, cooldowns, messages, deadlineExecutor());
    }

    DefaultRtpService(final ConfigurationManager configurations, final PlatformScheduler scheduler,
                      final RegionProviderRegistry regions, final TeleportCoordinator teleports,
                      final CooldownService cooldowns, final MessageService messages,
                      final java.util.concurrent.ScheduledExecutorService deadlines) {
        this.configurations = configurations;
        this.scheduler = scheduler;
        this.regions = regions;
        this.teleports = teleports;
        this.cooldowns = cooldowns;
        this.messages = messages;
        this.deadlines = deadlines;
    }

    private static java.util.concurrent.ScheduledExecutorService deadlineExecutor() {
        var timer = new java.util.concurrent.ScheduledThreadPoolExecutor(1,
                Thread.ofPlatform().daemon(true).name("EssentialsDX-RTP-deadline").factory());
        timer.setRemoveOnCancelPolicy(true);
        timer.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        return timer;
    }

    @Override
    public CompletionStage<Boolean> randomTeleport(final Player player) {
        return randomTeleport(player, configurations.file(CONFIG).getString("default-destination", "CURRENT"));
    }

    @Override
    public CompletionStage<Boolean> randomTeleport(final Player player, final String destinationId) {
        if (closed.get() || !player.isOnline()) return CompletableFuture.completedFuture(false);
        if (!enabled() || !player.hasPermission("essentialsdx.command.rtp")) {
            messages.send(player, "error.no-permission");
            return CompletableFuture.completedFuture(false);
        }
        final Search running = searches.get(player.getUniqueId());
        // Keep one bounded search per player. Repeated GUI clicks must not generate
        // independent chunks or let an older search replace a newer teleport.
        if (running != null) return running.result;
        final Duration remaining = remainingCooldown(player);
        if (!remaining.isZero()) {
            messages.send(player, "rtp.cooldown", Map.of("seconds", Math.max(1L, remaining.toSeconds())));
            return CompletableFuture.completedFuture(false);
        }
        final Optional<RtpProfile> selected = selectProfile(player, destinationId);
        if (selected.isEmpty()) {
            messages.send(player, "rtp.unavailable", Map.of(
                    "destination", destinationId == null ? "current" : destinationId));
            return CompletableFuture.completedFuture(false);
        }
        final RtpProfile profile = selected.get();
        final World world = profile.world;
        final WorldBorder border = world.getWorldBorder();
        final Location borderCenter = border.getCenter();
        final Optional<RtpArea> area = RtpArea.create(borderCenter.getX(), borderCenter.getZ(), border.getSize(),
                profile.minimumRadius, profile.maximumRadius);
        if (area.isEmpty()) {
            messages.send(player, "rtp.invalid-area", Map.of("destination", profile.displayName));
            return CompletableFuture.completedFuture(false);
        }
        final UUID playerId = player.getUniqueId();
        final RtpAdmission.Lease lease = admission.acquire(clamp(configurations.file(CONFIG)
                .getInt("search.maximum-concurrent", 8), 1, 128));
        if (lease == null) {
            messages.send(player, "rtp.busy");
            return CompletableFuture.completedFuture(false);
        }
        final Search search = new Search(playerId, lease);
        final Search previous = searches.putIfAbsent(playerId, search);
        if (previous != null) { lease.close(); return previous.result; }
        search.result.whenComplete((success, error) -> {
            search.finishSearching();
            search.releaseChunks();
            // Publish the cooldown before releasing ownership, including on an API
            // completion thread, so a second request cannot slip between the two.
            if (Boolean.TRUE.equals(success))
                cooldowns.start(playerId, COOLDOWN, Duration.ofSeconds(profile.cooldownSeconds));
            teleports.finishPreparation(playerId, search.cancel);
            searches.remove(playerId, search);
            if (configurations.file(CONFIG).getBoolean("search.log-diagnostics", false))
                Bukkit.getLogger().info("[EssentialsDX] RTP " + profile.id + " success=" + success
                        + " columns=" + search.columns + " unreadable=" + search.unreadable
                        + " surfaces=" + search.surfaces + " unsafe=" + search.unsafe + " handoffs=" + search.handoffs);
        });
        try {
            final int timeout = clamp(configurations.file(CONFIG).getInt("search.timeout-seconds", 30), 5, 120);
            final var deadline = deadlines.schedule(() -> {
                if (!search.searching.compareAndSet(true, false) || !search.result.complete(false)) return;
                scheduler.runEntity(player, () -> {
                    if (!closed.get() && !searches.containsKey(playerId)) messages.send(player, "rtp.timeout");
                }, () -> { });
            }, timeout, java.util.concurrent.TimeUnit.SECONDS);
            search.deadline.set(() -> deadline.cancel(false));
            if (search.result.isDone()) search.finishSearching();
            if (!active(search) || !teleports.prepare(player, search.cancel)) {
                search.cancel.run();
                return search.result;
            }
            if (!active(search)) {
                teleports.finishPreparation(playerId, search.cancel);
                return search.result;
            }
            messages.send(player, "rtp.searching", Map.of("destination", profile.displayName));
            final RtpContext rtpContext = new RtpContext(
                world,
                regions.active().currentRegion(player),
                player.getLocation().getYaw(),
                player.getLocation().getPitch(),
                area.get(),
                profile, SafetyValidator.Dimensions.capture(player)
            );
            attempt(player, rtpContext, 1, search);
        } catch (final RuntimeException failure) {
            failSearch(player, search, failure);
        }
        return search.result;
    }

    private void attempt(final Player player, final RtpContext context, final int attempt, final Search search) {
        try { attemptCandidate(player, context, attempt, search); }
        catch (final RuntimeException failure) { failSearch(player, search, failure); }
    }

    private void attemptCandidate(final Player player, final RtpContext context, final int attempt, final Search search) {
        if (!active(search)) return;
        search.releaseChunks();
        if (attempt > context.profile.maximumAttempts) {
            scheduler.runEntity(player, () -> {
                if (!active(search)) return;
                messages.send(player, "rtp.exhausted");
                if (search.ungenerated > 0 && search.columns == 0 && configurations.file(CONFIG).getBoolean("spigot.require-pre-generated-neighborhood", true)
                        && !scheduler.supportsAsyncChunkLoading(context.world))
                    messages.sendRaw(player, "<orange>Spigot RTP needs pre-generated destination neighborhoods.</orange> <gray>Ask an owner to pre-generate this world's RTP radius; review modules/rtp/config.yml → spigot.require-pre-generated-neighborhood.</gray>");
                search.result.complete(false);
            }, search.cancel);
            return;
        }
        final Optional<RtpArea.Column> selected = context.area.sample(ThreadLocalRandom.current());
        if (selected.isEmpty()) {
            attempt(player, context, attempt + 1, search);
            return;
        }
        final Candidate candidate = new Candidate(selected.get().x(), selected.get().z());
        final World world = context.world;
        final Location regionLocation = new Location(world, candidate.x + 0.5, world.getMinHeight() + 1.0,
                candidate.z + 0.5);
        if (configurations.file(CONFIG).getBoolean("spigot.require-pre-generated-neighborhood", true)
                && !scheduler.supportsAsyncChunkLoading(world)) {
            // A generated landing chunk alone is insufficient: the client requests its surrounding view.
            // One row per tick, no fresh generation and no chunk loading during the metadata preflight.
            final int radius = Math.max(2, Math.min(64, Bukkit.getViewDistance() + 1));
            preflightGenerated(player, context, candidate, attempt, search, regionLocation, radius, -radius);
            return;
        }
        loadCandidate(player, context, candidate, attempt, search, regionLocation, true);
    }

    private void preflightGenerated(Player player, RtpContext context, Candidate candidate, int attempt, Search search,
                                    Location regionLocation, int radius, int row) {
        if (!active(search)) return;
        scheduler.runRegion(regionLocation, () -> {
            try {
                if (!active(search)) return;
                int cx = candidate.x >> 4, cz = candidate.z >> 4;
                for (int x = -radius; x <= radius; x++) {
                    if (!context.world.isChunkGenerated(cx + x, cz + row)) {
                        search.ungenerated++;
                        attempt(player, context, attempt + 1, search); return;
                    }
                }
                if (row < radius) preflightGenerated(player, context, candidate, attempt, search, regionLocation, radius, row + 1);
                else loadCandidate(player, context, candidate, attempt, search, regionLocation, false);
            } catch (RuntimeException failure) { failSearch(player, search, failure); }
        }, search.cancel);
    }

    private void loadCandidate(Player player, RtpContext context, Candidate candidate, int attempt, Search search,
                               Location regionLocation, boolean generate) {
        if (!search.lease.beginIo()) return;
        CompletionStage<Boolean> loading;
        try {
            var chunks = scheduler.retainChunks(SafetyValidator.chunks(regionLocation, context.dimensions).stream()
                    .map(chunk -> chunk.center(regionLocation)).toList(), generate);
            search.chunks.set(chunks);
            if (!active(search)) search.releaseChunks();
            loading = chunks.ready();
        }
        catch (RuntimeException failure) { search.lease.endIo(); throw failure; }
        loading.whenComplete((loaded, error) -> {
                    search.lease.endIo();
                    if (!active(search)) return;
                    if (error != null || !Boolean.TRUE.equals(loaded)) {
                        if (error != null) {
                            failSearch(player, search, error);
                        } else {
                            attempt(player, context, attempt + 1, search);
                        }
                        return;
                    }
                    scheduler.runRegion(regionLocation, () -> validateCandidate(
                            player, context, candidate, attempt, search), search.cancel);
                });
    }

    private void validateCandidate(final Player player, final RtpContext context, final Candidate candidate,
                                   final int attempt, final Search search) {
        if (!active(search)) return;
        try {
            final World world = context.world;
            search.columns++;
            if (!readable(context, candidate)) {
                search.unreadable++;
                attempt(player, context, attempt + 1, search);
                return;
            }
            final int minimum = Math.max(world.getMinHeight() + 1, context.profile.minimumY);
            final int maximum = Math.min(world.getMaxHeight() - 2, context.profile.maximumY);
            if (minimum > maximum) { attempt(player, context, attempt + 1, search); return; }
            final int surface = clamp(world.getHighestBlockYAt(candidate.x, candidate.z),
                    world.getMinHeight(), maximum);
            validateSlice(player, context, candidate, attempt, search, surface,
                    Math.max(world.getMinHeight(), minimum - 2));
        } catch (final RuntimeException exception) { failSearch(player, search, exception); }
    }

    /** Bound collision work per region callback; cancellation and ownership are checked again between slices. */
    private void validateSlice(Player player, RtpContext context, Candidate candidate, int attempt, Search search,
                               int nextY, int minimum) {
        if (!active(search)) return;
        try {
            if (!readable(context, candidate)) { attempt(player, context, attempt + 1, search); return; }
            final SafetyValidator.ChunkAccess access = (x, z) -> scheduler.ownsChunk(context.world, x, z);
            final int stop = Math.max(minimum, nextY - 15);
            for (int y = nextY; y >= stop; y--) {
                if (!active(search)) return;
                Location column = new Location(context.world, candidate.x + .5, y, candidate.z + .5, context.yaw, context.pitch);
                for (Location location : safety.supportSurfaces(column, y, context.dimensions, access)) {
                    if (location.getY() < context.profile.minimumY || location.getY() > context.profile.maximumY) continue;
                    search.surfaces++;
                    if (safety.safe(location, context.dimensions, access)) {
                        search.handoffs++;
                        handoff(player, context, search, location); return;
                    }
                    search.unsafe++;
                }
            }
            if (stop <= minimum) { attempt(player, context, attempt + 1, search); return; }
            Location column = new Location(context.world, candidate.x + .5, stop - 1, candidate.z + .5);
            scheduler.runRegion(column, () -> validateSlice(player, context, candidate, attempt, search, stop - 1, minimum), search.cancel);
        } catch (final RuntimeException exception) { failSearch(player, search, exception); }
    }

    private void handoff(Player player, RtpContext context, Search search, Location destination) {
        final StoredLocation stored = StoredLocation.from(destination, context.region, null);
        scheduler.runEntity(player, () -> {
            try {
                if (!active(search)) return;
                if (!profileStillAllowed(player, context.profile)) { search.cancel.run(); return; }
                if (!search.searching.compareAndSet(true, false)) return;
                search.finishSearching();
                // A normal request cancels preparations, so release only this search's
                // token immediately before handing ownership to its teleport operation.
                teleports.finishPreparation(search.playerId, search.cancel);
                teleports.request(player, stored, "rtp", () -> profileStillAllowed(player, context.profile))
                        .whenComplete((success, error) -> {
                            if (error != null) search.result.completeExceptionally(error);
                            else search.result.complete(Boolean.TRUE.equals(success));
                        });
            } catch (final RuntimeException failure) { failSearch(player, search, failure); }
        }, search.cancel);
    }

    private void failSearch(final Player player, final Search search, final Throwable failure) {
        if (!search.result.complete(false)) return;
        Bukkit.getLogger().log(java.util.logging.Level.WARNING, "[EssentialsDX] RTP search failed", failure);
        scheduler.runEntity(player, () -> messages.send(player, "rtp.exhausted"), () -> { });
    }

    private boolean active(final Search search) {
        return !closed.get() && !search.result.isDone() && searches.get(search.playerId) == search;
    }

    private boolean enabled() {
        final var config = configurations.file(CONFIG);
        return config.getBoolean("enabled", true) && config.getBoolean("commands.rtp", true);
    }

    private boolean profileStillAllowed(final Player player, final RtpProfile profile) {
        if (closed.get() || !player.isOnline() || !enabled()
                || !player.hasPermission("essentialsdx.command.rtp")) return false;
        if (selectProfile(player, profile.id).filter(profile::equals).isPresent()) return true;
        messages.send(player, "rtp.unavailable", Map.of("destination", profile.displayName));
        return false;
    }

    private boolean readable(final RtpContext context, final Candidate candidate) {
        final World world = context.world;
        final SafetyValidator.ChunkAccess access = (x, z) -> scheduler.ownsChunk(world, x, z);
        return Bukkit.getWorld(world.getName()) == world && safety.readable(
                new Location(world, candidate.x + 0.5, 0, candidate.z + 0.5), context.dimensions, access);
    }

    private Optional<RtpProfile> selectProfile(final Player player, final String requestedId) {
        final ConfigurationSection destinations = configurations.file(WORLDS)
                .getConfigurationSection("destinations");
        if (destinations == null) {
            return Optional.empty();
        }
        final String requested = requestedId == null || requestedId.isBlank()
                ? "CURRENT" : requestedId.trim();
        String selectedId = requested;
        if (requested.equalsIgnoreCase("CURRENT")) {
            selectedId = destinations.getKeys(false).stream()
                    .filter(id -> destinations.getBoolean(id + ".enabled", true))
                    .filter(id -> destinations.getString(id + ".world", "")
                            .equalsIgnoreCase(player.getWorld().getName()))
                    .findFirst().orElse("");
        }
        if (selectedId.isBlank() || !destinations.isConfigurationSection(selectedId)) {
            final String lookup = selectedId;
            selectedId = destinations.getKeys(false).stream()
                    .filter(id -> id.equalsIgnoreCase(lookup)
                            || destinations.getString(id + ".world", "").equalsIgnoreCase(lookup))
                    .findFirst().orElse("");
        }
        if (selectedId.isBlank() || !destinations.getBoolean(selectedId + ".enabled", true)) {
            return Optional.empty();
        }
        final String permission = destinations.getString(selectedId + ".permission", "");
        if (permission != null && !permission.isBlank() && !player.hasPermission(permission)) {
            return Optional.empty();
        }
        final World world = Bukkit.getWorld(destinations.getString(selectedId + ".world", ""));
        if (world == null) {
            return Optional.empty();
        }
        final int defaultMinimum = configurations.file(CONFIG).getInt("minimum-radius", 500);
        final int minimumRadius = clamp(destinations.getInt(selectedId + ".minimum-radius", defaultMinimum),
                0, 29_999_999);
        final int defaultMaximum = configurations.file(CONFIG).getInt("maximum-radius", 5000);
        final int maximumRadius = clamp(destinations.getInt(selectedId + ".maximum-radius", defaultMaximum),
                1, 30_000_000);
        return Optional.of(new RtpProfile(
                selectedId,
                world,
                destinations.getString(selectedId + ".display-name", world.getName()),
                minimumRadius,
                maximumRadius,
                clamp(destinations.getInt(selectedId + ".minimum-y", world.getMinHeight() + 1),
                        world.getMinHeight() + 1, world.getMaxHeight() - 2),
                clamp(destinations.getInt(selectedId + ".maximum-y", world.getMaxHeight() - 2),
                        world.getMinHeight() + 1, world.getMaxHeight() - 2),
                clamp(destinations.getInt(selectedId + ".maximum-attempts",
                        configurations.file(CONFIG).getInt("maximum-attempts", 24)), 1, 128),
                clamp(destinations.getInt(selectedId + ".cooldown-seconds",
                        configurations.file(CONFIG).getInt("cooldown-seconds", 60)), 0, 86_400)
        ));
    }

    @Override
    public Duration remainingCooldown(final Player player) {
        return player.hasPermission("essentialsdx.rtp.cooldown.bypass")
                ? Duration.ZERO : cooldowns.remaining(player.getUniqueId(), COOLDOWN);
    }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        searches.values().forEach(search -> search.cancel.run());
        searches.clear();
        deadlines.shutdownNow();
    }

    public int activeSearches() { return searches.size(); }
    public int occupiedSearchSlots() { return admission.occupied(); }

    private static int clamp(final int value, final int minimum, final int maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private record Candidate(int x, int z) { }

    private static final class Search {
        private final UUID playerId;
        private final CompletableFuture<Boolean> result = new CompletableFuture<>();
        private final Runnable cancel = () -> result.complete(false);
        private final AtomicBoolean searching = new AtomicBoolean(true);
        private final java.util.concurrent.atomic.AtomicReference<Runnable> deadline =
                new java.util.concurrent.atomic.AtomicReference<>(() -> { });
        private final RtpAdmission.Lease lease;
        private final java.util.concurrent.atomic.AtomicReference<PlatformScheduler.ChunkLease> chunks = new java.util.concurrent.atomic.AtomicReference<>();
        private volatile int columns, ungenerated, unreadable, surfaces, unsafe, handoffs;
        private Search(final UUID playerId, RtpAdmission.Lease lease) { this.playerId = playerId; this.lease = lease; }
        private void finishSearching() {
            searching.set(false); deadline.getAndSet(() -> { }).run(); lease.close();
        }
        private void releaseChunks() { var lease = chunks.getAndSet(null); if (lease != null) lease.close(); }
    }

    private record RtpContext(World world, String region, float yaw, float pitch,
                              RtpArea area,
                              RtpProfile profile, SafetyValidator.Dimensions dimensions) { }

    private record RtpProfile(String id, World world, String displayName,
                              int minimumRadius, int maximumRadius, int minimumY, int maximumY,
                              int maximumAttempts, int cooldownSeconds) { }
}
