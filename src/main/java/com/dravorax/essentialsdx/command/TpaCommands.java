package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.settings.PlayerPreferences;
import com.dravorax.essentialsdx.settings.Preference;
import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.api.service.TpaService;
import com.dravorax.essentialsdx.api.service.TpaService.Direction;
import com.dravorax.essentialsdx.api.service.TpaService.PendingRequest;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.menu.MenuController;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import java.util.Map;
import java.util.Optional;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

public final class TpaCommands {
    private final TpaService tpa;
    private final TeleportCoordinator teleports;
    private final RegionProviderRegistry regions;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final MenuController menus;
    private final ConfigurationManager configurations;
    private final com.dravorax.essentialsdx.user.UserStateService users;

    public TpaCommands(final TpaService tpa, final TeleportCoordinator teleports,
                       final RegionProviderRegistry regions, final PlatformScheduler scheduler,
                       final MessageService messages, final MenuController menus,
                       final ConfigurationManager configurations) {
        this(tpa, teleports, regions, scheduler, messages, menus, configurations,
                new com.dravorax.essentialsdx.user.UserStateService());
    }

    public TpaCommands(final TpaService tpa, final TeleportCoordinator teleports,
                       final RegionProviderRegistry regions, final PlatformScheduler scheduler,
                       final MessageService messages, final MenuController menus,
                       final ConfigurationManager configurations,
                       final com.dravorax.essentialsdx.user.UserStateService users) {
        this.tpa = tpa;
        this.teleports = teleports;
        this.regions = regions;
        this.scheduler = scheduler;
        this.messages = messages;
        this.menus = menus;
        this.configurations = configurations;
        this.users = users;
    }

    public boolean automatic(final CommandContext context) {
        var player = context.player();
        if (player.isEmpty()) return true;
        var owner = player.get();
        if (!owner.hasPermission("essentialsdx.command.tpaauto")
                || !owner.hasPermission("essentialsdx.command.tpa")) {
            messages.send(owner, "error.no-permission"); return true;
        }
        String choice = context.arguments().length == 0 ? "toggle" : context.lowerArgument(0);
        if (context.arguments().length > 1 || !java.util.Set.of("toggle", "on", "off", "status").contains(choice)) {
            messages.send(owner, "error.invalid-arguments", Map.of("usage", "/tpaauto [on|off|status]")); return true;
        }
        if (!choice.equals("status")) users.automaticTpa(owner.getUniqueId(),
                choice.equals("on") || choice.equals("toggle") && !users.automaticTpa(owner.getUniqueId()));
        messages.send(owner, users.automaticTpa(owner.getUniqueId()) ? "tpa.auto-enabled" : "tpa.auto-disabled");
        return true;
    }

    public boolean requestTo(final CommandContext context) {
        return request(context, Direction.TO_TARGET, "/tpa <player>");
    }

    public boolean requestHere(final CommandContext context) {
        return request(context, Direction.TARGET_TO_SENDER, "/tpahere <player>");
    }

    private boolean request(final CommandContext context, final Direction direction, final String usage) {
        final Optional<Player> senderOptional = context.player();
        if (senderOptional.isEmpty()) {
            return true;
        }
        if (context.arguments().length == 0 && configurations.file("modules/teleport/config.yml")
                .getBoolean("tpa.open-menu-without-player", true)) {
            final Player sender = senderOptional.get();
            final java.util.List<Player> candidates = Bukkit.getOnlinePlayers().stream()
                    .map(candidate -> (Player) candidate)
                    .filter(candidate -> !candidate.getUniqueId().equals(sender.getUniqueId()))
                    .filter(sender::canSee)
                    .sorted(java.util.Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER))
                    .toList();
            if (candidates.isEmpty()) {
                messages.send(sender, "tpa.no-targets");
            } else {
                menus.openTpaPlayers(sender, candidates, direction,
                        target -> createRequest(sender, target, direction));
            }
            return true;
        }
        if (context.arguments().length != 1) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", usage));
            return true;
        }
        final Player target = Bukkit.getPlayerExact(context.argument(0));
        if (target == null || !target.isOnline() || !senderOptional.get().canSee(target)) {
            messages.send(context.sender(), "error.player-not-found", Map.of("player", context.argument(0)));
            return true;
        }
        createRequest(senderOptional.get(), target, direction);
        return true;
    }

    private void createRequest(final Player sender, final Player target, final Direction direction) {
        if (!sender.hasPermission("essentialsdx.command.tpa")
                || !configurations.file("modules/teleport/config.yml").getBoolean("enabled", true)
                || !configurations.file("modules/teleport/config.yml").getBoolean("commands."
                + (direction == Direction.TO_TARGET ? "tpa" : "tpahere"), true)) {
            messages.send(sender, "error.no-permission");
            return;
        }
        if (!target.isOnline() || !sender.canSee(target)) {
            messages.send(sender, "error.player-not-found", Map.of("player", target.getName()));
            return;
        }
        if (!PlayerPreferences.permits(messages, target.getUniqueId(), Preference.REQUESTS)) {
            messages.send(sender, "tpa.recipient-unavailable");
            return;
        }
        final TpaService.RequestResult result = tpa.request(sender, target, direction);
        if (result == TpaService.RequestResult.RATE_LIMITED) {
            messages.send(sender, "antiabuse.tpa-rate");
            return;
        }
        if (result == TpaService.RequestResult.SELF) {
            messages.send(sender, "tpa.self");
            return;
        }
        messages.send(sender, "tpa.sent", Map.of("player", target.getName()));
        final String senderName = sender.getName();
        final PendingRequest reviewed = direction == Direction.TO_TARGET
                ? tpa.pendingFor(target.getUniqueId()).stream()
                    .filter(request -> request.senderId().equals(sender.getUniqueId()) && request.direction() == Direction.TO_TARGET)
                    .findFirst().orElse(null) : null;
        scheduler.runEntity(target, () -> {
            if (!PlayerPreferences.permits(messages, target.getUniqueId(), Preference.REQUESTS)) return;
            // Consent and provider permissions are read on the recipient's owner thread.
            // Never auto-accept /tpahere, and never resolve a replacement by sender name.
            if (reviewed != null && users.automaticTpa(target.getUniqueId())
                    && target.hasPermission("essentialsdx.command.tpaauto")
                    && configurations.file("modules/teleport/config.yml").getBoolean("commands.tpaauto", true)) {
                accept(target, senderName, reviewed);
                return;
            }
            final String directionText = direction == Direction.TO_TARGET ? "to you" : "you to them";
            messages.send(target, "tpa.received", Map.of("player", senderName, "direction", directionText));
            messages.sound(target, "tpa-received", 0.65f, 1.25f);
        }, () -> tpa.removePlayer(target.getUniqueId()));
    }

    public boolean accept(final CommandContext context) {
        final Optional<Player> targetOptional = context.player();
        if (targetOptional.isEmpty()) {
            return true;
        }
        final Player target = targetOptional.get();
        if (context.arguments().length == 0 && configurations.file("modules/teleport/config.yml")
                .getBoolean("tpa.open-pending-menu", true)) {
            final java.util.List<PendingRequest> pending = tpa.pendingFor(target.getUniqueId());
            if (pending.isEmpty()) {
                messages.send(target, "tpa.none");
            } else {
                menus.openPendingTpa(target, pending,
                        reviewed -> accept(target, reviewed.senderName(), reviewed),
                        reviewed -> deny(target, reviewed.senderName(), reviewed));
            }
            return true;
        }
        accept(target, context.arguments().length == 0 ? null : context.argument(0));
        return true;
    }

    private void accept(final Player target, final String senderName) {
        accept(target, senderName, null);
    }

    private void accept(final Player target, final String senderName, final PendingRequest reviewed) {
        if (!PlayerPreferences.permits(messages, target.getUniqueId(), Preference.REQUESTS)) {
            messages.send(target, "tpa.recipient-unavailable");
            return;
        }
        if (!target.hasPermission("essentialsdx.command.tpa")
                || !configurations.file("modules/teleport/config.yml").getBoolean("enabled", true)
                || !configurations.file("modules/teleport/config.yml").getBoolean("commands.tpaccept", true)) {
            messages.send(target, "error.no-permission");
            return;
        }
        final Optional<PendingRequest> request = reviewed == null ? tpa.accept(target, senderName)
                : tpa.acceptReviewed(target, reviewed);
        if (request.isEmpty()) {
            messages.send(target, "tpa.none");
            return;
        }
        final Player sender = Bukkit.getPlayer(request.get().senderId());
        if (sender == null || !sender.isOnline() || !target.canSee(sender)) {
            messages.send(target, "error.player-not-found", Map.of("player", request.get().senderName()));
            return;
        }
        messages.send(target, "tpa.accepted");
        if (request.get().direction() == Direction.TO_TARGET) {
            final StoredLocation destination = StoredLocation.from(target.getLocation(),
                    regions.active().currentRegion(target), null);
            scheduler.runEntity(sender,
                    () -> teleports.request(sender, destination, "tpa"),
                    () -> { });
        } else {
            scheduler.runEntity(sender, () -> {
                final StoredLocation destination = StoredLocation.from(sender.getLocation(),
                        regions.active().currentRegion(sender), null);
                scheduler.runEntity(target,
                        () -> teleports.request(target, destination, "tpahere"),
                        () -> { });
            }, () -> { });
        }
    }

    public boolean deny(final CommandContext context) {
        final Optional<Player> targetOptional = context.player();
        if (targetOptional.isEmpty()) {
            return true;
        }
        final Player target = targetOptional.get();
        deny(target, context.arguments().length == 0 ? null : context.argument(0));
        return true;
    }

    private void deny(final Player target, final String senderName) {
        deny(target, senderName, null);
    }

    private void deny(final Player target, final String senderName, final PendingRequest reviewed) {
        if (!target.hasPermission("essentialsdx.command.tpa")
                || !configurations.file("modules/teleport/config.yml").getBoolean("enabled", true)
                || !configurations.file("modules/teleport/config.yml").getBoolean("commands.tpdeny", true)) {
            messages.send(target, "error.no-permission");
            return;
        }
        final Optional<PendingRequest> request = reviewed == null ? tpa.deny(target, senderName)
                : tpa.denyReviewed(target, reviewed);
        if (request.isEmpty()) {
            messages.send(target, "tpa.none");
            return;
        }
        messages.send(target, "tpa.denied");
        final Player sender = Bukkit.getPlayer(request.get().senderId());
        if (sender != null) {
            final String targetName = target.getName();
            scheduler.runEntity(sender,
                    () -> messages.send(sender, "tpa.denied-sender", Map.of("player", targetName)),
                    () -> { });
        }
    }

    public boolean cancel(final CommandContext context) {
        final Optional<Player> sender = context.player();
        if (sender.isPresent()) {
            final boolean requestCancelled = tpa.cancelOutgoing(sender.get());
            final boolean teleportCancelled = teleports.cancel(sender.get());
            messages.send(context.sender(), requestCancelled || teleportCancelled ? "general.cancelled" : "tpa.none");
        }
        return true;
    }
}
