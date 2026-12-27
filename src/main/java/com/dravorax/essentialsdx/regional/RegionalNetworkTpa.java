package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.DravoraMultiRegionApi;
import com.dravora.multiregion.api.model.LogicalLocation;
import com.dravora.multiregion.api.model.Region;
import com.dravora.multiregion.api.network.NetworkPlayer;
import com.dravora.multiregion.api.network.NetworkPlayerService;
import com.dravora.multiregion.api.network.TeleportRequest;
import com.dravora.multiregion.api.network.TeleportRequestKind;
import com.dravora.multiregion.api.network.TeleportRequestListener;
import com.dravora.multiregion.api.network.TeleportRequestResult;
import com.dravora.multiregion.api.network.TeleportRequestService;
import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Semaphore;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** API 1.5 commands. The SDK owns durable consent and final network transfers. */
final class RegionalNetworkTpa implements AutoCloseable {
    private static final String PROVIDER = "essentialsdx";
    private static final String TELEPORT_CONFIG = "modules/teleport/config.yml";
    private static final String MENU = "modules/multiregion/menu.yml";
    private static final String UNAVAILABLE = "<red>Network teleport requests are unavailable right now.</red>";
    private static final String NOT_VISIBLE = "<muted>Choose another visible player who is online.</muted>";
    private static final int MAX_COMMANDS = 64;
    private static final int MAX_MOVE_CLAIMS = 512;
    private static final int MAX_CANCELLATIONS = 1024;
    private static final Duration MAX_INVITATION_TTL = Duration.ofMinutes(10);
    private static final long SLOW_MUTATION_TICKS = 200;

    private static final class Command {
        final UUID actor;
        final FencedPlayerWrite authority;
        final long revision;
        final String name;
        boolean mutating;
        volatile boolean cancellationRequested;
        TeleportRequest selected;

        Command(UUID actor, FencedPlayerWrite authority, long revision, String name) {
            this.actor = actor;
            this.authority = authority;
            this.revision = revision;
            this.name = name;
        }
    }

    private static final class MoveClaim {
        final TeleportRequest request;
        volatile boolean cancelled;
        MoveClaim(TeleportRequest request) { this.request = request; }
    }

    // The API 1.2 worker can link the regional plugin's field types without
    // resolving an SDK 1.5-only interface. Instantiate this only in network mode.
    private final class Callbacks implements TeleportRequestListener {
        @Override public void received(TeleportRequest request) { RegionalNetworkTpa.this.received(request); }
        @Override public void accepted(TeleportRequest request) { RegionalNetworkTpa.this.accepted(request); }
        @Override public void denied(TeleportRequest request) { RegionalNetworkTpa.this.denied(request); }
        @Override public void cancelled(TeleportRequest request) { RegionalNetworkTpa.this.cancelled(request); }
        @Override public boolean move(TeleportRequest request, UUID moverId, LogicalLocation destination) {
            return RegionalNetworkTpa.this.move(request, moverId, destination);
        }
    }

    private final DravoraMultiRegionApi api;
    private final RegionalSettings settings;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final ConfigurationManager configs;
    private final RegionalTravel travel;
    private final RegionalNetworkConsent consent;
    private final Clock clock;
    private final java.util.function.Function<UUID, CompletionStage<Boolean>> incomingAllowed;
    private final NetworkPlayerService directory;
    private final TeleportRequestService requests;
    private final AutoCloseable listener;
    private final ConcurrentMap<UUID, Command> commands = new ConcurrentHashMap<>();
    private final Semaphore commandSlots = new Semaphore(MAX_COMMANDS);
    private final Map<UUID, MoveClaim> moveClaims = new HashMap<>();
    private final Map<UUID, Instant> cancelledThrough = new HashMap<>();
    private Instant overflowCancelledThrough = Instant.MIN;
    private volatile boolean closed;

    RegionalNetworkTpa(DravoraMultiRegionApi api, RegionalSettings settings, PlatformScheduler scheduler,
                       MessageService messages, ConfigurationManager configs, RegionalTravel travel, RegionalNetworkConsent consent) {
        this(api, settings, scheduler, messages, configs, travel, consent, Clock.systemUTC());
    }

    RegionalNetworkTpa(DravoraMultiRegionApi api, RegionalSettings settings, PlatformScheduler scheduler,
                       MessageService messages, ConfigurationManager configs, RegionalTravel travel, RegionalNetworkConsent consent, Clock clock) {
        this(api, settings, scheduler, messages, configs, travel, consent, clock, null);
    }

    RegionalNetworkTpa(DravoraMultiRegionApi api, RegionalSettings settings, PlatformScheduler scheduler,
                       MessageService messages, ConfigurationManager configs, RegionalTravel travel, RegionalNetworkConsent consent,
                       Clock clock, java.util.function.Function<UUID, CompletionStage<Boolean>> incomingAllowed) {
        this.api = api;
        this.settings = settings;
        this.scheduler = scheduler;
        this.messages = messages;
        this.configs = configs;
        this.travel = travel;
        this.consent = consent;
        this.clock = clock;
        this.incomingAllowed = incomingAllowed;
        directory = Objects.requireNonNull(api.network());
        requests = Objects.requireNonNull(api.teleportRequests());
        listener = Objects.requireNonNull(requests.listen(new Callbacks()));
    }

    boolean available() { return !closed && directory.available() && requests.available(); }

    void request(Player player, String name, boolean here) {
        if (!validName(name) || player.getName().equalsIgnoreCase(name)) {
            tell(player, "tpa-not-visible", NOT_VISIBLE, Map.of());
            return;
        }
        String action = here ? "tpahere" : "tpa";
        Command command = begin(player, action);
        if (command == null) return;
        var kind = here ? TeleportRequestKind.TPAHERE : TeleportRequestKind.TPA;
        RegionalStages.read(() -> directory.find(name)).whenComplete((found, failure) -> onCommand(command, actor -> {
            if (failure != null) {
                unavailable(actor, command);
                return;
            }
            var destination = found.filter(target -> name.equalsIgnoreCase(target.name())
                    && !target.id().equals(command.actor) && visible(actor, target.id()));
            if (destination.isEmpty()) {
                finish(command);
                tell(actor, "tpa-not-visible", NOT_VISIBLE, Map.of());
                return;
            }
            NetworkPlayer target = destination.get();
            if (incomingAllowed == null) send(actor, command, target, kind);
            else RegionalStages.read(() -> incomingAllowed.apply(target.id())).whenComplete((allowed, error) -> onCommand(command, current -> {
                if (error != null) unavailable(current, command);
                else if (!Boolean.TRUE.equals(allowed) || !visible(current, target.id())) {
                    finish(command);
                    messages.send(current, "tpa.recipient-unavailable");
                } else send(current, command, target, kind);
            }));
        }));
    }

    private void send(Player actor, Command command, NetworkPlayer target, TeleportRequestKind kind) {
        mutate(actor, command, () -> requests.send(command.actor, target.name(), kind,
                TeleportRequestService.DEFAULT_TIME_TO_LIVE, PROVIDER), (current, result) -> {
            if (result.status() == TeleportRequestResult.Status.SENT
                    && result.request().filter(sent -> own(sent) && sent.senderId().equals(command.actor)
                            && sent.targetId().equals(target.id()) && sent.kind() == kind).isPresent()) {
                tell(current, "tpa-sent", "<lime>Request sent to <player>.</lime> <muted>Region:</muted> <aqua><region></aqua>",
                        Map.of("player", target.name(), "region", label(target)));
            } else report(current, result.status());
        });
    }

    private boolean acceptsRequests(UUID player) {
        return com.dravorax.essentialsdx.settings.PlayerPreferences.permits(messages, player,
                com.dravorax.essentialsdx.settings.Preference.REQUESTS);
    }

    void respond(Player player, String name, boolean accept) {
        if (accept && !acceptsRequests(player.getUniqueId())) {
            messages.send(player, "tpa.recipient-unavailable");
            return;
        }
        if (name != null && !validName(name)) {
            tell(player, "tpa-select", "<muted>Enter the sender's exact player name.</muted>", Map.of());
            return;
        }
        Command command = begin(player, accept ? "tpaccept" : "tpdeny");
        if (command == null) return;
        RegionalStages.read(() -> requests.incoming(command.actor)).whenComplete((incoming, failure) -> {
            var pending = failure == null ? incoming.stream()
                    .filter(request -> selectable(request, command.actor))
                    .filter(request -> name == null || request.senderName().equalsIgnoreCase(name))
                    .limit(2).toList() : null;
            onCommand(command, actor -> {
                if (pending == null) {
                    unavailable(actor, command);
                    return;
                }
                if (pending.size() != 1 || !selectable(pending.getFirst(), command.actor)
                        || accept && pending.getFirst().moverId().equals(command.actor) && cancelledByWatermark(pending.getFirst())
                        || !visible(actor, pending.getFirst().senderId())) {
                    finish(command);
                    report(actor, pending.size() > 1 ? TeleportRequestResult.Status.AMBIGUOUS : TeleportRequestResult.Status.NONE_PENDING);
                    return;
                }
                command.selected = pending.getFirst();
                if (!accept) answer(actor, command, false);
                else approve(command);
            });
        });
    }

    private void approve(Command command) {
        final CompletionStage<Boolean> approval;
        try {
            approval = Objects.requireNonNull(consent.approve(command.selected, command.authority));
        } catch (RuntimeException failure) {
            onCommand(command, actor -> unavailable(actor, command));
            return;
        }
        approval.whenComplete((approved, failure) -> onCommand(command, actor -> {
            if (failure != null || !Boolean.TRUE.equals(approved)) {
                unavailable(actor, command);
                return;
            }
            if (!selectable(command.selected, command.actor) || !visible(actor, command.selected.senderId())) {
                finish(command);
                report(actor, TeleportRequestResult.Status.NONE_PENDING);
                return;
            }
            answer(actor, command, true);
        }));
    }

    private void answer(Player actor, Command command, boolean accept) {
        if (accept && !acceptsRequests(command.actor)) {
            finish(command);
            messages.send(actor, "tpa.recipient-unavailable");
            return;
        }
        String sender = command.selected.senderName();
        mutate(actor, command, () -> accept ? requests.accept(command.actor, sender) : requests.deny(command.actor, sender), (current, result) -> {
            var status = result.status();
            if (status == (accept ? TeleportRequestResult.Status.ACCEPTED : TeleportRequestResult.Status.DENIED)
                    && result.request().filter(request -> sameInvitation(command.selected, request)).isPresent()) {
                tell(current, accept ? "tpa-accepted-target" : "tpa-denied",
                        accept ? "<lime>Request accepted.</lime>" : "<muted>Request declined.</muted>", Map.of("player", sender));
            } else {
                report(current, status);
            }
        });
    }

    void cancel(Player player) {
        if (!allowed(player, "tpcancel")) return;
        UUID id = player.getUniqueId();
        var active = commands.get(id);
        boolean awaitingMutation = active != null && active.mutating;
        // Publish cancellation before scanning move claims. A freshly accepted
        // callback must either see the flag or already be in the scan.
        if (awaitingMutation) active.cancellationRequested = true;
        recordCancellation(id);
        travel.cancel(player);
        if (awaitingMutation) {
            if (active.selected != null && active.selected.moverId().equals(id)) suppress(active.selected);
            tell(player, "tpa-cancel-pending", "<muted>Cancellation is queued while the request is being confirmed.</muted>", Map.of());
            return;
        }
        if (active != null) finish(active);
        cancelOutgoing(player);
    }

    private void cancelOutgoing(Player player) {
        Command command = begin(player, "tpcancel");
        if (command == null) return;
        RegionalStages.read(() -> requests.outgoing(command.actor)).whenComplete((pending, failure) -> onCommand(command, actor -> {
            if (failure != null) {
                unavailable(actor, command);
                return;
            }
            var selected = pending.filter(request -> own(request) && request.senderId().equals(command.actor)
                    && liveInvitation(request));
            if (selected.isEmpty()) {
                finish(command);
                tell(actor, "tpa-no-outgoing", "<muted>You have no pending outgoing request.</muted>", Map.of());
                return;
            }
            command.selected = selected.get();
            if (command.selected.moverId().equals(command.actor)) suppress(command.selected);
            mutate(actor, command, () -> requests.cancel(command.actor), (current, result) -> {
                if (result.status() == TeleportRequestResult.Status.CANCELLED
                        && result.request().filter(request -> sameInvitation(command.selected, request)).isPresent()) {
                    tell(current, "tpa-cancelled", "<muted>Request withdrawn.</muted>", Map.of());
                } else {
                    report(current, result.status());
                }
            });
        }));
    }

    private Command begin(Player actor, String action) {
        if (!allowed(actor, action) || !available()) {
            tell(actor, "tpa-network-unavailable", UNAVAILABLE, Map.of());
            return null;
        }
        var authority = authority(actor.getUniqueId());
        if (authority.isEmpty()) return null;
        if (!commandSlots.tryAcquire()) {
            report(actor, TeleportRequestResult.Status.RATE_LIMITED);
            return null;
        }
        var command = new Command(actor.getUniqueId(), authority.get(), configs.revision(), action);
        if (commands.putIfAbsent(command.actor, command) != null) {
            commandSlots.release();
            tell(actor, "tpa-command-pending", "<muted>Your previous request is still being confirmed.</muted>", Map.of());
            return null;
        }
        return command;
    }

    private void onCommand(Command command, Consumer<Player> action) {
        onPlayer(command.actor, actor -> {
            if (commands.get(command.actor) != command) return;
            if (!current(actor, command)) {
                finish(command);
                return;
            }
            action.accept(actor);
        }, () -> finish(command));
    }

    private boolean current(Player actor, Command command) {
        return allowed(actor, command.name) && available() && configs.revision() == command.revision
                && authority(command.actor).filter(command.authority::equals).isPresent();
    }

    private void mutate(Player actor, Command command, Supplier<CompletionStage<TeleportRequestResult>> invoke,
                        BiConsumer<Player, TeleportRequestResult> feedback) {
        command.mutating = true;
        final CompletionStage<TeleportRequestResult> stage;
        try {
            stage = Objects.requireNonNull(invoke.get());
        } catch (RuntimeException failure) {
            finish(command);
            tell(actor, "tpa-unconfirmed", "<orange>Request outcome could not be confirmed.</orange>", Map.of());
            return;
        }
        stage.whenComplete((result, failure) -> onCommand(command, current -> {
            finish(command);
            if (failure != null || result == null) {
                tell(current, "tpa-unconfirmed", "<orange>Request outcome could not be confirmed.</orange>", Map.of());
                return;
            }
            if (command.cancellationRequested && !command.name.equals("tpcancel")) {
                if (command.name.equals("tpa") || command.name.equals("tpahere")) {
                    recordCancellation(command.actor);
                    cancelOutgoing(current);
                }
                return;
            }
            feedback.accept(current, result);
        }));
        // A slow mutator may still commit. Retain its bounded slot until the answer
        // is definitive or this adapter closes instead of replaying the command.
        if (commands.get(command.actor) == command)
            scheduler.runLaterEntity(actor, () -> {
                if (commands.get(command.actor) == command && current(actor, command))
                    tell(actor, "tpa-unconfirmed", "<orange>Request outcome could not be confirmed yet.</orange>", Map.of());
            }, () -> { }, SLOW_MUTATION_TICKS);
    }

    private void finish(Command command) {
        if (commands.remove(command.actor, command)) commandSlots.release();
    }

    private void unavailable(Player actor, Command command) {
        finish(command);
        tell(actor, "tpa-network-unavailable", UNAVAILABLE, Map.of());
    }

    private void received(TeleportRequest request) {
        if (!own(request)) return;
        onPlayer(request.targetId(), target -> {
            UUID id = request.targetId();
            var binding = authority(id);
            if (binding.isEmpty() || !acceptsRequests(id) || !selectable(request, id)
                    || !allowed(target, "tpaccept") || !visible(target, request.senderId())) return;
            RegionalStages.read(() -> directory.find(request.senderId())).exceptionally(error -> Optional.empty())
                    .thenCombine(RegionalStages.read(() -> requests.incoming(id)),
                            (source, pending) -> pending.stream().anyMatch(invitation -> sameInvitation(request, invitation))
                                    ? Optional.of(source.filter(player -> player.id().equals(request.senderId()))
                                            .map(this::label).orElse("Unknown region"))
                                    : Optional.<String>empty())
                    .whenComplete((region, failure) -> onPlayer(id, recipient -> {
                        if (failure != null || region.isEmpty() || !selectable(request, id) || !allowed(recipient, "tpaccept")
                                || !acceptsRequests(id) || !authority(id).equals(binding) || !visible(recipient, request.senderId())) return;
                        boolean here = request.kind() == TeleportRequestKind.TPAHERE;
                        tell(recipient, "tpa-received", "<aqua><player></aqua> <muted>in</muted> <aqua><region></aqua> "
                                        + "<body>requests <direction>.</body> <lime>Use /tpaccept <player></lime>",
                                Map.of("player", request.senderName(), "region", region.get(),
                                        "direction", here ? "you to teleport to them" : "to teleport to you"));
                        messages.sound(recipient, "tpa-received", .6f, 1.25f);
                    }, () -> { }));
        }, () -> { });
    }

    private void accepted(TeleportRequest request) {
        notifySender(request, "tpa-accepted", "<lime><player> accepted your teleport request.</lime>");
    }

    private void denied(TeleportRequest request) {
        notifySender(request, "tpa-declined", "<muted><player> declined your teleport request.</muted>");
    }

    private void cancelled(TeleportRequest request) {
        if (!own(request)) return;
        suppress(request);
        onPlayer(request.targetId(), target -> {
            if (allowed(target, "tpaccept") && visible(target, request.senderId()))
                tell(target, "tpa-withdrawn", "<muted><player> withdrew the teleport request.</muted>", Map.of("player", request.senderName()));
        }, () -> { });
    }

    private void notifySender(TeleportRequest request, String key, String message) {
        if (!own(request)) return;
        onPlayer(request.senderId(), sender -> {
            if (allowed(sender, request.kind() == TeleportRequestKind.TPAHERE ? "tpahere" : "tpa") && visible(sender, request.targetId()))
                tell(sender, key, message, Map.of("player", request.targetName()));
        }, () -> { });
    }

    private boolean move(TeleportRequest request, UUID moverId, LogicalLocation destination) {
        if (!own(request)) return false;
        // Returning false would make the SDK bypass this plugin's countdown.
        try {
            if (available() && destination != null && request.moverId().equals(moverId)
                    && !request.destinationPlayerId().equals(moverId) && liveInvitation(request)) {
                var move = claim(request);
                if (move != null) onPlayer(moverId, actor -> prepareMove(actor, move, destination), () -> { });
            }
        } catch (RuntimeException ignored) {
            // The invitation remains claimed. An error cannot authorize SDK fallback.
        }
        return true;
    }

    private void prepareMove(Player actor, MoveClaim move, LogicalLocation point) {
        var request = move.request;
        var mover = request.moverId();
        UUID target = request.destinationPlayerId();
        boolean here = request.kind() == TeleportRequestKind.TPAHERE;
        String action = here ? "tpaccept" : "tpa";
        var moverBinding = authority(mover);
        Player initialLocalTarget = Bukkit.getPlayer(target);
        var targetBinding = initialLocalTarget == null ? Optional.<FencedPlayerWrite>empty() : authority(target);
        if (move.cancelled || moverBinding.isEmpty() || !allowed(actor, action) || initialLocalTarget != null
                && (targetBinding.isEmpty() || !actor.canSee(initialLocalTarget))) return;
        RegionalStages.read(() -> api.regions().regionFor(point)).whenComplete((region, failure) -> onPlayer(mover, player -> {
            if (move.cancelled || !allowed(player, action) || !authority(mover).equals(moverBinding)) return;
            if (failure != null || region.isEmpty()) {
                tell(player, "tpa-network-unavailable", UNAVAILABLE, Map.of());
                return;
            }
            final CompletionStage<Boolean> approval;
            try {
                approval = Objects.requireNonNull(consent.claim(request, moverBinding.orElseThrow()));
            } catch (RuntimeException unavailable) {
                return;
            }
            approval.whenComplete((claimed, claimFailure) -> onPlayer(mover, current -> {
                BooleanSupplier stillAllowed = () -> available() && !move.cancelled && allowed(current, action)
                        && authority(mover).equals(moverBinding) && targetAvailable(current, target, targetBinding);
                if (claimFailure != null || !Boolean.TRUE.equals(claimed) || !stillAllowed.getAsBoolean()) return;
                travel.networkTpa(current, point, region.get().id(), here, stillAllowed,
                        () -> directory.teleportToPlayer(mover, target, PROVIDER, here ? "ESSENTIALSDX_TPAHERE" : "ESSENTIALSDX_TPA"));
            }, () -> { }));
        }, () -> { }));
    }

    private boolean targetAvailable(Player mover, UUID target, Optional<FencedPlayerWrite> binding) {
        Player localTarget = Bukkit.getPlayer(target);
        if (localTarget == null) return binding.isEmpty();
        var current = authority(target);
        return current.isPresent() && (binding.isEmpty() || current.equals(binding)) && mover.canSee(localTarget);
    }

    void expire() {
        synchronized (moveClaims) {
            Instant now = clock.instant();
            moveClaims.values().removeIf(move -> move.request.expired(now));
            Instant oldestCutoff = now.minus(MAX_INVITATION_TTL);
            cancelledThrough.values().removeIf(cutoff -> !cutoff.isAfter(oldestCutoff));
            if (!overflowCancelledThrough.isAfter(oldestCutoff)) overflowCancelledThrough = Instant.MIN;
        }
    }

    private void recordCancellation(UUID mover) {
        synchronized (moveClaims) {
            Instant now = clock.instant();
            if (cancelledThrough.containsKey(mover) || cancelledThrough.size() < MAX_CANCELLATIONS) {
                cancelledThrough.merge(mover, now, RegionalNetworkTpa::later);
            } else {
                // Do not evict another mover's cancellation to admit new travel.
                overflowCancelledThrough = later(overflowCancelledThrough, now);
            }
            moveClaims.values().stream().filter(move -> move.request.moverId().equals(mover)).forEach(move -> move.cancelled = true);
        }
    }

    private boolean cancelledByWatermark(TeleportRequest request) {
        synchronized (moveClaims) {
            return !request.created().isAfter(overflowCancelledThrough)
                    || !request.created().isAfter(cancelledThrough.getOrDefault(request.moverId(), Instant.MIN));
        }
    }

    private static Instant later(Instant one, Instant two) { return one.isAfter(two) ? one : two; }

    private MoveClaim claim(TeleportRequest request) {
        synchronized (moveClaims) {
            var command = commands.get(request.moverId());
            if (closed || !liveInvitation(request) || cancelledByWatermark(request) || command != null && command.cancellationRequested
                    || moveClaims.size() >= MAX_MOVE_CLAIMS
                    || moveClaims.containsKey(request.id())) return null;
            var move = new MoveClaim(request);
            moveClaims.put(request.id(), move);
            return move;
        }
    }

    private void suppress(TeleportRequest request) {
        synchronized (moveClaims) {
            var pending = moveClaims.get(request.id());
            if (pending == null) pending = claim(request);
            if (pending != null) pending.cancelled = true;
        }
    }

    private void onPlayer(UUID id, Consumer<Player> action, Runnable absent) {
        if (closed) {
            absent.run();
            return;
        }
        Player player = Bukkit.getPlayer(id);
        if (player == null) {
            absent.run();
            return;
        }
        // Lookup retrieves the handle only. Permissions and visibility are owner-thread reads.
        try {
            scheduler.runEntity(player, () -> {
                if (!closed && player.isOnline()) action.accept(player); else absent.run();
            }, absent);
        } catch (RuntimeException unavailable) {
            absent.run();
        }
    }

    private boolean allowed(Player actor, String command) {
        var config = configs.file(TELEPORT_CONFIG);
        return !closed && actor.isOnline() && actor.hasPermission("essentialsdx.command.tpa")
                && configs.file(RegionalSettings.FILE).getBoolean("enabled", false)
                && config.getBoolean("enabled", true) && config.getBoolean("commands." + command, true)
                && authority(actor.getUniqueId()).isPresent();
    }

    private Optional<FencedPlayerWrite> authority(UUID player) {
        return api.authority().currentWrite(player).filter(write -> write.serverId().equals(settings.serverId()));
    }

    private static boolean visible(Player viewer, UUID player) {
        Player local = Bukkit.getPlayer(player);
        return local == null || viewer.canSee(local);
    }

    private String label(NetworkPlayer player) {
        return api.regions().cachedRegion(player.regionId()).map(Region::displayName).orElse(player.regionId());
    }

    private static boolean validName(String name) {
        return name != null && !name.isBlank() && name.length() <= 64
                && name.codePoints().noneMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c));
    }

    private boolean selectable(TeleportRequest request, UUID target) {
        return own(request) && request.targetId().equals(target) && liveInvitation(request);
    }

    private boolean liveInvitation(TeleportRequest request) {
        return !request.expired(clock.instant()) && Duration.between(request.created(), request.expires()).compareTo(MAX_INVITATION_TTL) <= 0;
    }

    private static boolean sameInvitation(TeleportRequest selected, TeleportRequest answer) {
        return own(answer) && selected.id().equals(answer.id()) && selected.senderId().equals(answer.senderId())
                && selected.targetId().equals(answer.targetId()) && selected.kind() == answer.kind();
    }

    private static boolean own(TeleportRequest request) { return request != null && PROVIDER.equals(request.providerId()); }

    private void report(Player actor, TeleportRequestResult.Status status) {
        switch (status) {
            case NOT_FOUND, SELF -> tell(actor, "tpa-not-visible", NOT_VISIBLE, Map.of());
            case RATE_LIMITED -> tell(actor, "tpa-rate", "<muted>Please wait before sending another request.</muted>", Map.of());
            case NONE_PENDING -> tell(actor, "tpa-none-pending", "<muted>No matching teleport request is pending.</muted>", Map.of());
            case AMBIGUOUS -> tell(actor, "tpa-select", "<muted>Use /tpaccept name or /tpdeny name for one unexpired request.</muted>", Map.of());
            case UNAVAILABLE -> tell(actor, "tpa-network-unavailable", UNAVAILABLE, Map.of());
            default -> tell(actor, "tpa-unconfirmed", "<orange>Request outcome could not be confirmed.</orange>", Map.of());
        }
    }

    private void tell(Player actor, String key, String fallback, Map<String, Object> values) {
        messages.sendRaw(actor, configs.file(MENU).getString("messages." + key, fallback), values);
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        commands.values().forEach(this::finish);
        synchronized (moveClaims) {
            moveClaims.clear();
            cancelledThrough.clear();
            overflowCancelledThrough = Instant.MIN;
        }
        try {
            listener.close();
        } catch (Exception failure) {
            // The closed listener still rejects its own callbacks if unregistering failed.
            Bukkit.getLogger().warning("Could not unregister the EssentialsDX network teleport-request listener cleanly.");
        }
    }
}
