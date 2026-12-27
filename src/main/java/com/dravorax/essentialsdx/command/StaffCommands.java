package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;

public final class StaffCommands {
    private static final Set<String> MANDATORY_SUDO_BLOCKS = Set.of(
            "op", "deop", "stop", "restart", "reload", "sudo", "execute");
    private static final String STAFF = "modules/staff/config.yml";
    private static final Object UNRESTRICTED = new Object();
    private static final List<String> DEFAULT_SUDO_ALLOWLIST = List.of("essentialsdx:ping");
    private final UserStateService users;
    private final ConfigurationManager configurations;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final ToDoubleFunction<Player> maximumHealth;
    private final Function<UUID, ?> playerAuthority;
    private final SpectateOwnership spectateOwnership = new SpectateOwnership();
    private final java.util.concurrent.ConcurrentMap<UUID, RegionalCamera> regionalCameras =
            new java.util.concurrent.ConcurrentHashMap<>();

    private record RegionalCamera(Player viewer, Player target, GameMode origin, BooleanSupplier allowed) { }

    public StaffCommands(final UserStateService users, final ConfigurationManager configurations,
                         final PlatformScheduler scheduler, final MessageService messages) {
        this(id -> UNRESTRICTED, users, configurations, scheduler, messages);
    }

    /** The authority lookup must be safe from any thread. Null means this worker cannot act for the player. */
    public StaffCommands(final Function<UUID, ?> playerAuthority, final UserStateService users,
                         final ConfigurationManager configurations, final PlatformScheduler scheduler,
                         final MessageService messages) {
        this(users, configurations, scheduler, messages, playerAuthority, player -> {
            final var attribute = player.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
            return attribute == null ? 20D : attribute.getValue();
        });
    }

    /** Thin native-registry boundary; headless tests do not boot a Minecraft attribute registry. */
    StaffCommands(final UserStateService users, final ConfigurationManager configurations,
                  final PlatformScheduler scheduler, final MessageService messages,
                  final ToDoubleFunction<Player> maximumHealth) {
        this(users, configurations, scheduler, messages, id -> UNRESTRICTED, maximumHealth);
    }

    StaffCommands(final UserStateService users, final ConfigurationManager configurations,
                  final PlatformScheduler scheduler, final MessageService messages,
                  final Function<UUID, ?> playerAuthority, final ToDoubleFunction<Player> maximumHealth) {
        this.users = users;
        this.configurations = configurations;
        this.scheduler = scheduler;
        this.messages = messages;
        this.playerAuthority = Objects.requireNonNull(playerAuthority);
        this.maximumHealth = Objects.requireNonNull(maximumHealth);
    }

    public Object authority(final UUID player) {
        return player == null ? UNRESTRICTED : playerAuthority.apply(player);
    }

    public boolean authorityCurrent(final UUID player, final Object captured) {
        return captured != null && captured.equals(authority(player));
    }

    private boolean requireAuthority(final Player player) {
        if (authority(player.getUniqueId()) != null) return true;
        messages.send(player, "error.action-recheck");
        return false;
    }

    public boolean socialSpy(final CommandContext context) {
        final Player player = context.player().orElse(null);
        if (player == null || !requireAuthority(player)) {
            return true;
        }
        final boolean enabled = users.toggleSocialSpy(player.getUniqueId());
        messages.send(player, enabled ? "staff.socialspy-on" : "staff.socialspy-off");
        return true;
    }

    public boolean commandSpy(final CommandContext context) {
        final Player player = context.player().orElse(null);
        if (player == null || !requireAuthority(player)) {
            return true;
        }
        final boolean enabled = users.toggleCommandSpy(player.getUniqueId());
        messages.send(player, enabled ? "staff.commandspy-on" : "staff.commandspy-off");
        return true;
    }

    public boolean staffChat(final CommandContext context) {
        final Player player = context.sender() instanceof Player sender ? sender : null;
        if (player != null && !requireAuthority(player)) return true;
        if (context.arguments().length == 0) {
            if (player != null) {
                final boolean enabled = users.toggleStaffChat(player.getUniqueId());
                messages.send(player, enabled ? "staff.chat-on" : "staff.chat-off");
            }
            return true;
        }
        if (player != null && context.arguments().length == 1
                && (context.argument(0).equalsIgnoreCase("on") || context.argument(0).equalsIgnoreCase("off"))) {
            final boolean enabled = context.argument(0).equalsIgnoreCase("on");
            users.staffChat(player.getUniqueId(), enabled);
            messages.send(player, enabled ? "staff.chat-on" : "staff.chat-off");
            return true;
        }
        final UUID sender = player == null ? null : player.getUniqueId();
        broadcastStaff(context.sender().getName(), context.joinedFrom(0), sender, authority(sender));
        return true;
    }

    public boolean sudo(final CommandContext context) {
        if (context.arguments().length < 2) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/sudo <player> <command>"));
            return true;
        }
        final Player target = Bukkit.getPlayerExact(context.argument(0));
        if (target == null) {
            messages.send(context.sender(), "error.player-not-found", Map.of("player", context.argument(0)));
            return true;
        }
        final String reviewedCommand = reviewSudoCommand(context.joinedFrom(1), configurations.file(STAFF));
        if (reviewedCommand == null) {
            messages.send(context.sender(), "staff.sudo-blocked");
            return true;
        }
        final long revision = configurations.revision();
        AuthorizedTargetAction.dispatchWithPermission(scheduler, context.sender(), target, "essentialsdx.command.sudo",
                () -> staffActionEnabled("sudo", revision), () -> {
            final String targetName = target.getName();
            final boolean accepted = target.performCommand(reviewedCommand);
            respond(context.sender(), () -> messages.send(context.sender(),
                    accepted ? "staff.sudo-complete" : "staff.sudo-failed",
                    Map.of("player", targetName, "command", reviewedCommand.split(" ", 2)[0])));
        }, () -> messages.send(context.sender(), "error.action-recheck"));
        return true;
    }

    public static String reviewSudoCommand(String command, org.bukkit.configuration.ConfigurationSection policy) {
        if (command == null || command.codePoints().anyMatch(Character::isISOControl)) return null;
        final Set<String> blocked = policy.getStringList("blocked-sudo-commands").stream()
                .map(value -> value.replaceFirst("^/", "").toLowerCase(Locale.ROOT).trim())
                .collect(Collectors.toUnmodifiableSet());
        return allowedSudoCommand(command.trim().replaceFirst("^/", "").trim(), blocked,
                policy.contains("allowed-sudo-commands") ? policy.getStringList("allowed-sudo-commands") : DEFAULT_SUDO_ALLOWLIST);
    }

    static String allowedSudoCommand(final String command, final Set<String> blocked, final List<String> allowed) {
        if (isSudoBlocked(command, blocked) || command.codePoints().anyMatch(Character::isISOControl)) return null;
        final int space = command.indexOf(' ');
        final String label = (space < 0 ? command : command.substring(0, space)).toLowerCase(Locale.ROOT);
        final String resolved = label.contains(":") ? label : "essentialsdx:" + label;
        if (!resolved.matches("[a-z0-9_.-]+:[a-z0-9_.-]+") || !allowed.contains(resolved)
                || isSudoBlocked(resolved, blocked)) return null;
        return space < 0 ? resolved : resolved + command.substring(space);
    }

    static boolean isSudoBlocked(final String rawCommand, final Set<String> configuredBlocks) {
        if (rawCommand == null) {
            return true;
        }
        final String command = rawCommand.replaceFirst("^/", "").trim();
        if (command.isBlank() || command.length() > 512) {
            return true;
        }
        final String root = command.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        final String bareRoot = root.substring(root.lastIndexOf(':') + 1);
        return configuredBlocks.contains(root) || configuredBlocks.contains(bareRoot)
                || MANDATORY_SUDO_BLOCKS.contains(bareRoot);
    }

    public boolean spectate(final CommandContext context) {
        final Player viewer = context.sender() instanceof Player player ? player : null;
        if (viewer == null) {
            return true;
        }
        if (stoppingSpectate(context)) return stopSpectating(viewer);
        if (context.arguments().length != 1) {
            messages.send(viewer, "error.invalid-arguments", Map.of("usage", "/spectate <player|off>"));
            return true;
        }
        final Player target = Bukkit.getPlayerExact(context.argument(0));
        if (target == null || target == viewer || !viewer.canSee(target)) {
            messages.send(context.sender(), "error.player-not-found", Map.of("player", context.argument(0)));
            return true;
        }
        if (scheduler.isFolia()) {
            messages.send(viewer, "error.folia-cross-entity");
            return true;
        }
        return startSpectating(viewer, target, () -> true);
    }

    public boolean regionalSpectate(CommandContext context) {
        return regionalSpectate(context, ignored -> false, (viewer, target) -> true);
    }

    public boolean regionalSpectate(CommandContext context, Predicate<Player> travelRestricted,
                                    BiPredicate<UUID, UUID> sameManagedRegion) {
        final Player viewer = context.player().orElse(null);
        if (viewer == null) return true;
        final UUID viewerId = viewer.getUniqueId();
        final Object viewerAuthority = authority(viewerId);
        if (viewerAuthority == null) {
            messages.send(viewer, "error.action-recheck");
            return true;
        }
        if (stoppingSpectate(context)) return stopSpectating(viewer);
        if (travelRestricted.test(viewer)) {
            messages.send(viewer, "error.action-recheck");
            return true;
        }
        if (context.arguments().length != 1) {
            messages.send(viewer, "error.invalid-arguments", Map.of("usage", "/spectate <player|off>"));
            return true;
        }
        final Player target = Bukkit.getPlayerExact(context.argument(0));
        if (target == null || target == viewer || !canAttachNearby(viewer, target)) return refuseRegionalCamera(viewer);
        final UUID targetId = target.getUniqueId();
        final Object targetAuthority = authority(targetId);
        if (targetAuthority == null || !sameManagedRegion.test(viewerId, targetId)) return refuseRegionalCamera(viewer);
        final long revision = configurations.revision();
        BooleanSupplier allowed = () -> authorityCurrent(viewerId, viewerAuthority)
                && authorityCurrent(targetId, targetAuthority) && staffActionEnabled("spectate", revision)
                && viewer.hasPermission("essentialsdx.command.spectate") && !travelRestricted.test(viewer)
                && sameManagedRegion.test(viewerId, targetId)
                && spectateOwnership.owns(scheduler, viewer, target)
                && target.isOnline() && viewer.getWorld() == target.getWorld() && viewer.canSee(target);
        var previous = regionalCameras.get(viewerId);
        GameMode origin = previous != null && previous.viewer() == viewer ? previous.origin()
                : users.spectatorOrigin(viewerId).orElse(viewer.getGameMode());
        boolean handled = startSpectating(viewer, target, () -> allowed.getAsBoolean() && canAttachNearby(viewer, target));
        if (viewer.getGameMode() == GameMode.SPECTATOR && viewer.getSpectatorTarget() == target) {
            var camera = new RegionalCamera(viewer, target, origin, allowed);
            regionalCameras.put(viewerId, camera);
            watchCamera(viewerId, camera);
        }
        return handled;
    }

    /** Only active, command-started cameras schedule a check. Never scan players or follow a foreign tick owner. */
    private void watchCamera(UUID viewerId, RegionalCamera camera) {
        scheduler.runEntity(camera.viewer(), () -> {
            if (regionalCameras.get(viewerId) != camera) return;
            if (camera.viewer().getGameMode() == GameMode.SPECTATOR
                    && camera.viewer().getSpectatorTarget() == camera.target() && camera.allowed().getAsBoolean()) {
                watchCamera(viewerId, camera);
            } else {
                stopSpectating(camera.viewer());
            }
        }, () -> regionalCameras.remove(viewerId, camera));
    }

    public boolean regionalCameraActive(UUID player) { return regionalCameras.containsKey(player); }

    private boolean canAttachNearby(Player viewer, Player target) {
        // Folia's native camera API reads both entities on the caller's region.
        // Its immediate camera packet also requires the target to track this viewer.
        return spectateOwnership.owns(scheduler, viewer, target)
                && viewer.isOnline() && target.isOnline() && viewer.getWorld() == target.getWorld()
                && viewer.canSee(target) && target.getTrackedBy().contains(viewer);
    }

    private boolean refuseRegionalCamera(Player viewer) {
        messages.send(viewer, "staff.spectate-regional-attachment-unavailable");
        return true;
    }

    private boolean startSpectating(Player viewer, Player target, BooleanSupplier current) {
        if (!current.getAsBoolean()) {
            messages.send(viewer, "error.action-recheck");
            return true;
        }
        UUID id = viewer.getUniqueId();
        GameMode previous = viewer.getGameMode();
        users.beginSpectating(id, previous);
        if (previous != GameMode.SPECTATOR) viewer.setGameMode(GameMode.SPECTATOR);
        if (viewer.getGameMode() != GameMode.SPECTATOR) {
            users.finishSpectating(id);
            messages.send(viewer, "staff.spectate-start-refused");
            return true;
        }
        // Changing mode fires a cancellable plugin event. Recheck authority and
        // ownership after that event and before mutating native camera state.
        if (!current.getAsBoolean() || !attachCamera(viewer, target)) {
            if (previous != GameMode.SPECTATOR && viewer.getSpectatorTarget() == null)
                restoreSpectatorMode(viewer, previous);
            messages.send(viewer, "staff.spectate-start-refused");
            return true;
        }
        messages.send(viewer, "staff.spectate-on", Map.of("player", target.getName()));
        return true;
    }

    private static boolean attachCamera(Player viewer, Player target) {
        try {
            viewer.setSpectatorTarget(target);
            return viewer.getSpectatorTarget() == target;
        } catch (IllegalArgumentException | IllegalStateException unavailable) {
            return false;
        }
    }

    private static boolean stoppingSpectate(CommandContext context) {
        return context.arguments().length == 0
                || context.arguments().length == 1 && context.argument(0).equalsIgnoreCase("off");
    }

    private boolean stopSpectating(Player viewer) {
        UUID id = viewer.getUniqueId();
        var camera = regionalCameras.get(id);
        if (viewer.getGameMode() == GameMode.SPECTATOR) {
            viewer.setSpectatorTarget(null);
            if (viewer.getSpectatorTarget() != null
                    || !restoreSpectatorMode(viewer, camera == null
                            ? users.spectatorOrigin(id).orElse(GameMode.SURVIVAL) : camera.origin())) {
                messages.send(viewer, "staff.spectate-stop-refused");
                return true;
            }
        } else users.finishSpectating(id);
        if (camera != null) regionalCameras.remove(id, camera);
        messages.send(viewer, "staff.spectate-off");
        return true;
    }

    private boolean restoreSpectatorMode(Player viewer, GameMode previous) {
        if (previous != GameMode.SPECTATOR) viewer.setGameMode(previous);
        if (viewer.getGameMode() != previous) return false;
        users.finishSpectating(viewer.getUniqueId());
        return true;
    }

    public boolean inspect(final CommandContext context) {
        if (context.arguments().length != 1) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/inspect <player>"));
            return true;
        }
        final Player target = Bukkit.getPlayerExact(context.argument(0));
        final Player viewer = context.player().orElse(null);
        final UUID viewerId = viewer == null ? null : viewer.getUniqueId();
        final Object viewerAuthority = authority(viewerId);
        if (viewerAuthority == null) {
            messages.send(context.sender(), "error.action-recheck");
            return true;
        }
        final UUID targetId = target == null ? null : target.getUniqueId();
        final Object targetAuthority = target == null ? null : authority(targetId);
        if (targetAuthority == null || !visibleForInspection(viewer, target, targetAuthority)) {
            messages.send(context.sender(), "error.player-not-found", Map.of("player", context.argument(0)));
            return true;
        }
        final long revision = configurations.revision();
        AuthorizedTargetAction.dispatchWithPermission(scheduler, context.sender(), target, "essentialsdx.command.inspect",
                () -> staffActionEnabled("inspect", revision) && authorityCurrent(viewerId, viewerAuthority)
                        && authorityCurrent(targetId, targetAuthority), () -> {
            final var position = target.getLocation();
            final String location = target.getWorld().getName() + " @ " + position.getBlockX()
                    + ", " + position.getBlockY() + ", " + position.getBlockZ();
            final String targetName = target.getName();
            final String health = Math.round(target.getHealth()) + "/"
                    + Math.round(maximumHealth.applyAsDouble(target));
            final GameMode mode = target.getGameMode();
            final String ping = target.getPing() + "ms";
            respond(context.sender(), () -> {
                // A completed snapshot is still private if the viewer loses access before delivery.
                if (!staffActionEnabled("inspect", revision)
                        || !authorityCurrent(viewerId, viewerAuthority) || !authorityCurrent(targetId, targetAuthority)
                        || !visibleForInspection(viewer, target, targetAuthority)
                        || !context.sender().hasPermission("essentialsdx.command.inspect")) {
                    messages.send(context.sender(), "error.action-recheck"); return;
                }
                messages.sendUnprefixed(context.sender(), "staff.inspect-title", Map.of("player", targetName));
                messages.sendUnprefixed(context.sender(), "staff.inspect-line", Map.of(
                        "label", "UUID", "value", targetId));
                messages.sendUnprefixed(context.sender(), "staff.inspect-line", Map.of(
                        "label", "Location", "value", location));
                messages.sendUnprefixed(context.sender(), "staff.inspect-line", Map.of(
                        "label", "Health", "value", health));
                messages.sendUnprefixed(context.sender(), "staff.inspect-line", Map.of(
                        "label", "Mode", "value", mode));
                messages.sendUnprefixed(context.sender(), "staff.inspect-line", Map.of(
                        "label", "Ping", "value", ping));
            });
        }, () -> messages.send(context.sender(), "error.action-recheck"));
        return true;
    }

    private static boolean visibleForInspection(final Player viewer, final Player target, final Object targetAuthority) {
        return targetAuthority == UNRESTRICTED || viewer == null || viewer == target || viewer.canSee(target);
    }

    private boolean staffActionEnabled(String command, long revision) {
        return configurations.revision() == revision
                && configurations.file("modules/staff/config.yml").getBoolean("enabled", true)
                && configurations.file("modules/staff/config.yml").getBoolean("commands." + command, true);
    }

    private void respond(org.bukkit.command.CommandSender sender, Runnable reply) {
        if (sender instanceof Player actor) scheduler.runEntity(actor, reply, () -> { });
        else scheduler.runGlobal(reply, () -> { });
    }

    public void broadcastStaff(final Player sender, final String content, final Object senderAuthority) {
        broadcastStaff(sender.getName(), content, sender.getUniqueId(), senderAuthority);
    }

    private void broadcastStaff(final String sender, final String content, final UUID senderId,
                                final Object senderAuthority) {
        final long revision = configurations.revision();
        if (!staffActionEnabled("staffchat", revision) || !authorityCurrent(senderId, senderAuthority)) return;
        for (final Player recipient : Bukkit.getOnlinePlayers()) {
            final UUID recipientId = recipient.getUniqueId();
            final Object recipientAuthority = authority(recipientId);
            if (recipientAuthority == null) continue;
            scheduler.runEntity(recipient, () -> {
                if (authorityCurrent(recipientId, recipientAuthority) && authorityCurrent(senderId, senderAuthority)
                        && staffActionEnabled("staffchat", revision) && recipient.hasPermission("essentialsdx.staffchat.receive"))
                    messages.sendUnprefixed(recipient, "staff.chat-line", Map.of("player", sender, "message", content));
            }, () -> { });
        }
        Bukkit.getConsoleSender().sendMessage(messages.legacy(
                configurations.file("modules/staff/config.yml").getString("staffchat-prefix", "<red>Staff</red>")
                        + " <gray><player>:</gray> <white><message></white>",
                Map.of("player", sender, "message", content)));
    }
}
