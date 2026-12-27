package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.DravoraMultiRegionApi;
import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.settings.PlayerPreferences;
import com.dravorax.essentialsdx.settings.Preference;
import java.util.*;
import java.util.concurrent.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** Same-backend consent only. Region metadata does not masquerade as a remote bus. */
final class RegionalTpa {
    private static final String CONFIG = "modules/teleport/config.yml";
    /** Identity changes on each activation, even when a player toggles off and on within one session. */
    private static final class AutoConsent {
        final FencedPlayerWrite authority;
        AutoConsent(FencedPlayerWrite authority) { this.authority = authority; }
    }
    private static final class Request {
        private final UUID sender;
        private final UUID target;
        private final String senderName;
        private final boolean here;
        private final long expires;
        private final FencedPlayerWrite senderAuthority;
        private final FencedPlayerWrite targetAuthority;
        private final AutoConsent automatic;
        private volatile boolean ready;

        private Request(UUID sender, UUID target, String senderName, boolean here, long expires,
                        FencedPlayerWrite senderAuthority, FencedPlayerWrite targetAuthority, AutoConsent automatic) {
            this.sender = sender;
            this.target = target;
            this.senderName = senderName;
            this.here = here;
            this.expires = expires;
            this.senderAuthority = senderAuthority;
            this.targetAuthority = targetAuthority;
            this.automatic = automatic;
        }
    }
    private final Map<UUID, Request> pending = new ConcurrentHashMap<>();
    private final Map<UUID, Long> throttle = new ConcurrentHashMap<>();
    private final Map<UUID, AutoConsent> automatic = new ConcurrentHashMap<>();
    private final DravoraMultiRegionApi api; private final RegionalSettings settings; private final PlatformScheduler scheduler;
    private final MessageService messages; private final ConfigurationManager configs; private final RegionalTravel travel;
    private final java.util.function.LongSupplier clock;
    private final PlayerWriteQueue writes;
    RegionalTpa(DravoraMultiRegionApi api, RegionalSettings settings, PlatformScheduler scheduler, MessageService messages,
                ConfigurationManager configs, RegionalTravel travel, PlayerWriteQueue writes) {
        this(api, settings, scheduler, messages, configs, travel, writes, System::nanoTime);
    }
    RegionalTpa(DravoraMultiRegionApi api, RegionalSettings settings, PlatformScheduler scheduler, MessageService messages,
                ConfigurationManager configs, RegionalTravel travel, PlayerWriteQueue writes, java.util.function.LongSupplier clock) {
        this.api = api; this.settings = settings; this.scheduler = scheduler; this.messages = messages; this.configs = configs; this.travel = travel;
        this.clock = clock;
        this.writes = writes;
    }
    boolean automatic(CommandContext context) {
        String choice = context.arguments().length == 0 ? "toggle" : context.lowerArgument(0);
        if (context.arguments().length > 1 || !Set.of("toggle", "on", "off", "status").contains(choice)) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/tpaauto [on|off|status]"));
            return true;
        }
        context.player().ifPresent(player -> scheduler.runEntity(player, () -> automatic(player, choice), () -> { }));
        return true;
    }
    private void automatic(Player player, String choice) {
        if (!allowed(player, "tpaauto") || !player.hasPermission("essentialsdx.command.tpaauto")) {
            messages.send(player, "error.no-permission");
            return;
        }
        UUID id = player.getUniqueId();
        AutoConsent active = automatic.get(id);
        if (choice.equals("off") || choice.equals("toggle") && optedIn(id, active)) {
            if (active != null) automatic.remove(id, active);
            messages.send(player, "tpa.auto-disabled");
            return;
        }
        if (!choice.equals("status") && !optedIn(id, active)) {
            var authority = authority(id);
            if (authority.isEmpty() || !canReceive(player) || !recipientAllowsRequests(id)) {
                messages.send(player, "error.action-recheck");
                return;
            }
            active = new AutoConsent(authority.get());
            automatic.put(id, active);
            if (!optedIn(id, active)) automatic.remove(id, active);
        }
        messages.send(player, mayAutoAccept(player, active) ? "tpa.auto-enabled" : "tpa.auto-disabled");
    }
    void request(Player sender, String name, boolean here) {
        var target = Bukkit.getPlayerExact(name);
        if (target == null || !sender.canSee(target) || target.getUniqueId().equals(sender.getUniqueId())) {
            travel.say(sender, "tpa-local", "<muted>Choose another visible player on this backend. Cross-backend TPA is not available.</muted>"); return;
        }
        if (!recipientAllowsRequests(target.getUniqueId())) {
            messages.send(sender, "tpa.recipient-unavailable");
            return;
        }
        long now = clock.getAsLong();
        if (now - throttle.getOrDefault(sender.getUniqueId(), now - TimeUnit.SECONDS.toNanos(4)) < TimeUnit.SECONDS.toNanos(3)) {
            travel.say(sender, "tpa-rate", "<muted>Please wait before sending another request.</muted>"); return;
        }
        throttle.put(sender.getUniqueId(), now);
        // Both participants must be local. Current authority supplies the binding;
        // immutable cached topology supplies labels, never live admission. Remote
        // session-directory round trips add no authority to this local request.
        var fromAuthority=authority(sender.getUniqueId());
        var toAuthority=authority(target.getUniqueId());
        var from=fromAuthority.flatMap(a->api.regions().cachedRegion(a.regionId()));
        var to=toAuthority.flatMap(a->api.regions().cachedRegion(a.regionId()));
        String command = here ? "tpahere" : "tpa";
        if (to.isEmpty() || from.isEmpty() || !allowed(sender, command) || !sender.canSee(target)) {
            travel.say(sender, "tpa-unavailable", "<red>The player's authoritative region could not be confirmed.</red>");
            return;
        }
        String senderName = sender.getName(), senderRegion = from.get().displayName();
        String targetName = target.getName(), targetRegion = to.get().displayName();
        var request = new Request(sender.getUniqueId(), target.getUniqueId(), senderName, here,
                now + TimeUnit.SECONDS.toNanos(60), fromAuthority.orElseThrow(), toAuthority.orElseThrow(),
                here ? null : automatic.get(target.getUniqueId()));
        // Register the intent before the write gate so cancellation can retire it
        // while queued. No asynchronous callback inserts it back into the map.
        pending.put(request.sender, request);
        Runnable discard = () -> pending.remove(request.sender, request);
        writes.submit(request.sender, () -> current(request) && bound(request))
                .whenComplete((admitted, writeError) -> scheduler.runEntity(sender, () -> {
                    if (writeError != null || !Boolean.TRUE.equals(admitted) || !current(request)
                            || !allowed(sender, command) || !bound(request)) {
                        discard.run();
                        return;
                    }
                    messages.sendRaw(sender, configs.file("modules/multiregion/menu.yml").getString("messages.tpa-sent", "<lime>Request sent to <player></lime> <muted>· Region:</muted> <aqua><region></aqua>"), Map.of("player", targetName, "region", targetRegion));
                    scheduler.runEntity(target, () -> {
                        if (!current(request) || !canReceive(target) || !target.canSee(sender)
                                || !recipientAllowsRequests(request.target) || !bound(request)) {
                            discard.run();
                            return;
                        }
                        request.ready = true;
                        if (request.automatic != null && acceptExact(target, sender, request, request.automatic)) return;
                        messages.sendRaw(target, configs.file("modules/multiregion/menu.yml").getString("messages.tpa-received", "<aqua><player></aqua> <muted>in</muted> <aqua><region></aqua> <body>requests <direction>.</body> <lime>Use /tpaccept <player></lime>"), Map.of("player", senderName, "region", senderRegion, "direction", here ? "you to teleport to them" : "to teleport to you"));
                        messages.sound(target, "tpa-received", .6f, 1.25f);
                    }, discard);
                }, discard));
    }
    void respond(Player target, String senderName, boolean accept) {
        if (accept && !recipientAllowsRequests(target.getUniqueId())) {
            messages.send(target, "tpa.recipient-unavailable");
            return;
        }
        var choices = pending.values().stream().filter(request -> request.ready && request.target.equals(target.getUniqueId()) && !expired(request))
                .filter(request -> senderName == null || request.senderName.equalsIgnoreCase(senderName)).limit(2).toList();
        if (choices.size() != 1) { travel.say(target, "tpa-select", "<muted>Use /tpaccept <player> or /tpdeny <player> for one unexpired request.</muted>"); return; }
        var request = choices.getFirst();
        if (!accept) {
            if (allowed(target, "tpdeny") && current(request) && bound(request) && pending.remove(request.sender, request))
                travel.say(target, "tpa-denied", "<muted>Request declined.</muted>");
            return;
        }
        var sender = Bukkit.getPlayer(request.sender);
        if (sender == null || !acceptExact(target, sender, request, null))
            travel.say(target, "tpa-local", "<muted>The requester or their original invitation is no longer available on this backend.</muted>");
    }
    private boolean acceptExact(Player recipient, Player requester, Request request, AutoConsent consent) {
        if (!request.ready || !current(request) || !bound(request) || !request.target.equals(recipient.getUniqueId())
                || !request.sender.equals(requester.getUniqueId()) || !canReceive(recipient)
                || !recipient.canSee(requester) || !recipientAllowsRequests(request.target)
                || consent != null && (request.here || !mayAutoAccept(recipient, consent))
                || !pending.remove(request.sender, request)) return false;
        if (request.here) scheduler.runEntity(requester, () -> destination(requester, recipient, request, null), () -> { });
        else destination(recipient, requester, request, consent);
        return true;
    }
    private void destination(Player destination, Player mover, Request request, AutoConsent consent) {
        boolean here = request.here;
        if (!stillAllowed(request, consent) || !allowed(destination, here ? "tpahere" : "tpaccept")
                || !destination.canSee(mover)) return;
        var location = destination.getLocation();
        if (location.getWorld() == null) return;
        String world = settings.worlds().entrySet().stream().filter(entry -> entry.getValue().equals(location.getWorld().getName()))
                .map(Map.Entry::getKey).findFirst().orElse(null);
        if (world == null) return;
        FencedPlayerWrite binding = here ? request.senderAuthority : request.targetAuthority;
        final RegionalSettings.Point point;
        try {
            point = new RegionalSettings.Point(world, location.getX(), location.getY(), location.getZ(), location.getYaw(), location.getPitch());
        } catch (IllegalArgumentException unavailable) {
            return;
        }
        scheduler.runEntity(mover, () -> {
            java.util.function.BooleanSupplier valid = () -> stillAllowed(request, consent)
                    && allowed(mover, here ? "tpaccept" : "tpa") && mover.canSee(destination);
            if (!valid.getAsBoolean()) return;
            if (consent == null) {
                travel.tpa(mover, point, binding.regionId(), here, valid);
            } else {
                travel.guardedTpa(mover, point, binding.regionId(), valid,
                        () -> reviewAutomatic(destination, mover, request, consent));
                messages.send(mover, "tpa.accepted");
            }
        }, () -> { });
    }
    private CompletionStage<Boolean> reviewAutomatic(Player recipient, Player requester, Request request, AutoConsent consent) {
        var reviewed = new CompletableFuture<Boolean>();
        scheduler.runEntity(recipient, () -> reviewed.complete(stillAllowed(request, consent)
                && mayAutoAccept(recipient, consent) && recipient.canSee(requester)), () -> reviewed.complete(false));
        return reviewed;
    }
    private boolean stillAllowed(Request request, AutoConsent consent) {
        var file = configs.file(CONFIG);
        return bound(request) && recipientAllowsRequests(request.target) && file.getBoolean("enabled", true)
                && file.getBoolean("commands.tpaccept", true)
                && file.getBoolean(request.here ? "commands.tpahere" : "commands.tpa", true)
                && (consent == null || !expired(request) && file.getBoolean("commands.tpaauto", true)
                        && optedIn(request.target, consent));
    }
    private boolean bound(Request request) {
        return authority(request.sender).filter(request.senderAuthority::equals).isPresent()
                && authority(request.target).filter(request.targetAuthority::equals).isPresent();
    }
    private Optional<FencedPlayerWrite> authority(UUID id) {
        return api.authority().currentWrite(id).filter(write -> write.serverId().equals(settings.serverId()));
    }
    private boolean optedIn(UUID player, AutoConsent consent) {
        return consent != null && automatic.get(player) == consent
                && authority(player).filter(consent.authority::equals).isPresent();
    }
    private boolean canReceive(Player player) {
        return allowed(player, "tpaccept");
    }
    private boolean mayAutoAccept(Player recipient, AutoConsent consent) {
        return optedIn(recipient.getUniqueId(), consent) && allowed(recipient, "tpaauto")
                && canReceive(recipient) && recipient.hasPermission("essentialsdx.command.tpaauto")
                && recipientAllowsRequests(recipient.getUniqueId());
    }
    private boolean recipientAllowsRequests(UUID id) {
        return PlayerPreferences.permits(messages, id, Preference.REQUESTS);
    }
    private boolean allowed(Player player, String command) {
        var file = configs.file(CONFIG);
        return player.isOnline() && player.hasPermission("essentialsdx.command.tpa") && file.getBoolean("enabled", true)
                && file.getBoolean("commands." + command, true) && configs.file(RegionalSettings.FILE).getBoolean("enabled", false)
                && authority(player.getUniqueId()).isPresent();
    }
    private boolean current(Request request) { return pending.get(request.sender) == request && !expired(request); }
    private boolean expired(Request request) { return clock.getAsLong() - request.expires >= 0; }
    void remove(UUID player) {
        pending.remove(player);
        pending.entrySet().removeIf(entry -> entry.getValue().target.equals(player));
        throttle.remove(player);
    }
    void retire(UUID player) {
        automatic.remove(player);
        remove(player);
    }
    void expire() { pending.entrySet().removeIf(entry -> expired(entry.getValue())); }
    void clear() { automatic.clear(); pending.clear(); throttle.clear(); }
}
