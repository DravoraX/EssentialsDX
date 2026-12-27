package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.command.CommandRegistry;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.integration.LuckPermsRanks;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.DurationParser;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.moderation.PunishmentPolicy;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;

/** Owner-thread authorization for durable account restrictions. */
final class RegionalPunishmentCommands implements AutoCloseable {
    private static final String CONFIG = "modules/moderation/config.yml";
    private static final String COMMAND_PERMISSION = "essentialsdx.command.";
    private static final UUID CONSOLE = new UUID(0, 0);
    private static final String CHANGED = "The player session, staff access, or configuration changed. Review and retry.";
    private static final int MAX_PENDING = 128;
    private static final long REQUEST_WINDOW = TimeUnit.SECONDS.toNanos(10);
    private static final long WRITE_WINDOW = TimeUnit.SECONDS.toNanos(1);
    private static final Logger LOGGER = Logger.getLogger("EssentialsDX");

    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final Backend muteBackend;
    private final Backend banBackend;
    private final Backend movementBackend;
    private final OfflineTargetLookup offlineLookup;
    private final RegionalPreferences ownership;
    private final RegionalStaffServices staff;
    private final Consumer<Player> activate;
    private final LongSupplier clock;
    private final Map<UUID, Request> pending = new HashMap<>();
    private volatile boolean closed;

    RegionalPunishmentCommands(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                               Backend muteBackend, Backend banBackend, Backend movementBackend, OfflineTargetLookup offlineLookup,
                               RegionalPreferences ownership, RegionalStaffServices staff, Consumer<Player> activate) {
        this(configs, scheduler, messages, muteBackend, banBackend, movementBackend, offlineLookup, ownership, staff, activate, System::nanoTime);
    }

    RegionalPunishmentCommands(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                               Backend muteBackend, Backend banBackend, Backend movementBackend, OfflineTargetLookup offlineLookup,
                               RegionalPreferences ownership, RegionalStaffServices staff, Consumer<Player> activate,
                               LongSupplier clock) {
        this.configs = configs;
        this.scheduler = scheduler;
        this.messages = messages;
        this.muteBackend = muteBackend;
        this.banBackend = banBackend;
        this.movementBackend = movementBackend;
        this.offlineLookup = offlineLookup;
        this.ownership = ownership;
        this.staff = staff;
        this.activate = activate;
        this.clock = clock;
    }

    void install(CommandRegistry commands) {
        for (Action action : Action.values()) {
            if (action == Action.WARN || action == Action.KICK || action == Action.BLACKLIST) continue;
            commands.register(action.label, action.commandPermission(), action.module(),
                    context -> execute(context, action), context -> suggestions(context, action));
        }
    }

    private List<String> suggestions(CommandContext context, Action action) {
        if (action == Action.UNBAN_IP || context.arguments().length > 1
                || !enabled(action) || !permitted(context.sender(), action)) return List.of();
        var actor = context.sender() instanceof Player player ? player : null;
        return Bukkit.getOnlinePlayers().stream()
                .filter(target -> staff.authority(target.getUniqueId()) != null)
                .filter(target -> actor == null || actor.canSee(target))
                .map(Player::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    boolean execute(CommandContext context, Action action) {
        CommandSender sender = context.sender();
        if (!permitted(sender, action)) {
            messages.send(sender, "error.no-permission");
            return true;
        }
        if (!enabled(action)) {
            if (action.ip()) deny(sender, "Shared Regional IP bans are disabled.");
            else messages.send(sender, "error.no-permission");
            return true;
        }
        if (action == Action.UNBAN_IP) return revokeIp(context);
        int reasonStart = action.hasDuration() ? 2 : 1;
        if (context.arguments().length < reasonStart + (action == Action.IP_BAN ? 1 : 0)) {
            messages.send(sender, "error.invalid-arguments", Map.of("usage", action.usage));
            return true;
        }
        Duration duration = Duration.ZERO;
        if (action.hasDuration()) {
            duration = DurationParser.parse(context.argument(1)).orElse(null);
            if (duration == null || (duration.isZero() && action != Action.IP_BAN)) {
                messages.send(sender, "moderation.invalid-duration");
                return true;
            }
        }
        var text = text(context, action, reasonStart);
        if (text == null) return true;

        long revision = configs.revision();
        Player player = sender instanceof Player actor ? actor : null;
        if (player != null) activate.accept(player);
        UUID actorId = player == null ? CONSOLE : player.getUniqueId();
        Object actorStamp = player == null ? null : staff.authority(actorId);
        var actorLease = player == null ? null : ownership.authority(actorId).orElse(null);
        if (player != null && (actorStamp == null || actorLease == null || !player.isOnline())) {
            deny(sender, CHANGED);
            return true;
        }

        String account = context.argument(0);
        boolean permitsOffline = action == Action.UNBAN && player == null;
        UUID suppliedId = permitsOffline ? exactUuid(account) : null;
        Player target = suppliedId == null ? Bukkit.getPlayerExact(account) : Bukkit.getPlayer(suppliedId);
        UUID targetId = target == null ? null : target.getUniqueId();
        Object targetStamp = targetId == null ? null : staff.authority(targetId);
        var targetLease = targetStamp == null ? null : ownership.authority(targetId).orElse(null);
        boolean offline = permitsOffline && target == null && (suppliedId != null || account.matches("[A-Za-z0-9_]{1,16}"));
        if (!offline && (targetLease == null || player != null && !player.canSee(target))) {
            messages.send(sender, "error.player-not-found", Map.of("player", account));
            return true;
        }
        if (actorId.equals(targetId)) {
            deny(sender, "You cannot change your own " + action.subject() + ".");
            return true;
        }

        var request = new Request(UUID.randomUUID(), action, sender, player, actorId, actorStamp, actorLease,
                target, targetId, targetStamp, targetLease, duration, text, revision, clock.getAsLong() + REQUEST_WINDOW);
        if (!reserve(request)) {
            messages.send(sender, "antiabuse.slow-down");
            return true;
        }
        if (offline) loadOfflineTarget(request, suppliedId == null ? account : suppliedId.toString());
        else loadRank(request);
        return true;
    }

    private boolean revokeIp(CommandContext context) {
        var sender = context.sender();
        if (sender instanceof Player) {
            deny(sender, "Use a worker console to revoke an IP ban.");
            return true;
        }
        var reference = context.arguments().length < 2 ? null : exactUuid(context.argument(0));
        if (reference == null) {
            messages.send(sender, "error.invalid-arguments", Map.of("usage", Action.UNBAN_IP.usage));
            return true;
        }
        var reason = text(context, Action.UNBAN_IP, 1);
        if (reason == null) return true;
        long now = clock.getAsLong();
        var request = new Request(UUID.randomUUID(), Action.UNBAN_IP, sender, null, CONSOLE, null, null, null, null,
                null, null, Duration.ZERO, reason, configs.revision(), now + REQUEST_WINDOW);
        if (!reserve(request)) {
            messages.send(sender, "antiabuse.slow-down");
            return true;
        }
        var actor = new Actor(CONSOLE, sender.getName(), null);
        var subject = new Target(reference, reference.toString(), null);
        onActor(request, () -> {
            if (!current(request) || !permitted(sender, request.action)) {
                finish(request, () -> deny(sender, CHANGED));
                return;
            }
            long sampled = clock.getAsLong();
            dispatch(request, actor, subject, () -> clock.getAsLong() - sampled < WRITE_WINDOW && current(request));
        });
        return true;
    }

    private static UUID exactUuid(String value) {
        if (value.length() != 36) return null;
        try {
            UUID id = UUID.fromString(value);
            return id.toString().equalsIgnoreCase(value) ? id : null;
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    private void loadOfflineTarget(Request request, String account) {
        try {
            offlineLookup.find(account).orTimeout(5, TimeUnit.SECONDS).whenComplete((found, error) -> {
                if (error != null) failure(request, "Could not verify a known account. Try again.");
                else onActor(request, () -> revokeOffline(request, account, found));
            });
        } catch (RuntimeException failure) {
            failure(request, "Could not verify a known account. Try again.");
        }
    }

    private void revokeOffline(Request request, String account, Optional<OfflineTarget> found) {
        if (!current(request) || !permitted(request.sender, request.action)) {
            finish(request, () -> deny(request.sender, CHANGED));
            return;
        }
        if (found.isEmpty()) {
            finish(request, () -> messages.send(request.sender, "error.player-not-found", Map.of("player", account)));
            return;
        }
        OfflineTarget subject = found.orElseThrow();
        UUID suppliedId = exactUuid(account);
        if (CONSOLE.equals(subject.id()) || suppliedId != null && !suppliedId.equals(subject.id())) {
            finish(request, () -> messages.send(request.sender, "error.player-not-found", Map.of("player", account)));
            return;
        }
        if (Bukkit.getPlayer(subject.id()) != null) {
            finish(request, () -> deny(request.sender, "The target session changed. Retry with the exact player name."));
            return;
        }
        var actor = new Actor(CONSOLE, request.sender.getName(), null);
        long sampled = clock.getAsLong();
        BooleanSupplier valid = () -> clock.getAsLong() - sampled < WRITE_WINDOW && current(request);
        dispatch(request, actor, new Target(subject.id(), subject.name(), null), valid);
    }

    private RegionalKickCommands.Text text(CommandContext context, Action action, int reasonStart) {
        if (action.revoking()) {
            String reason = context.joinedFrom(reasonStart).strip();
            if (reason.isEmpty() && (action.ip() || configs.file(PunishmentPolicy.FILE).getBoolean("revocation-reason-required", true))) {
                deny(context.sender(), action.ip() ? "Supply an audit reason after the ban reference." : "Supply an audit reason after the player name.");
                return null;
            }
            if (reason.length() > 1_000 || reason.codePoints().anyMatch(Character::isISOControl)) {
                deny(context.sender(), "Use up to 1,000 characters for the audit reason and remove control characters.");
                return null;
            }
            return new RegionalKickCommands.Text(reason.isEmpty() ? "No revocation reason supplied" : reason, "");
        }
        String fallback = action.ip() ? "" : configs.file(CONFIG).getString("default-reason", "No reason provided");
        var text = RegionalKickCommands.parse(context.arguments(), reasonStart, fallback);
        if (text == null) {
            deny(context.sender(), "Use at most 1,000 characters for the reason and 4,000 for evidence. Remove control characters.");
        } else if (action.ip() && text.reason().length() < 8) {
            deny(context.sender(), "Use a reason of at least eight characters for an IP ban.");
            return null;
        }
        return text;
    }

    private void loadRank(Request request) {
        try {
            if (!Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
                authorize(request, permission -> false);
                return;
            }
            LuckPermsRanks.load(request.targetId).orTimeout(5, TimeUnit.SECONDS).whenComplete((networkRank, error) -> {
                if (error == null) onActor(request, () -> authorize(request, networkRank));
                else failure(request, "LuckPerms rank could not be checked. Try again.");
            });
        } catch (RuntimeException | LinkageError failure) {
            failure(request, "Rank or session access could not be checked. Try again.");
        }
    }

    private void authorize(Request request, Predicate<String> networkRank) {
        if (!current(request) || !permitted(request.sender, request.action)
                || request.player != null && (!request.player.isOnline() || !request.player.canSee(request.target))) {
            finish(request, () -> deny(request.sender, CHANGED));
            return;
        }
        var policy = new PunishmentPolicy(configs.file(PunishmentPolicy.FILE));
        var role = policy.role(request.sender::hasPermission, request.sender.isOp(), request.player == null);
        if (!request.action.revoking()) {
            String denied = request.action.ip()
                    ? policy.ipBanDenial(request.sender::hasPermission, role, request.duration, request.text.evidence())
                    : policy.denial(request.sender::hasPermission, role, 0, false, request.action.type,
                            request.duration, request.text.evidence());
            if (denied != null) {
                finish(request, () -> deny(request.sender, denied));
                return;
            }
        }
        var actor = new Actor(request.actorId, request.sender.getName(), request.actorLease);
        long sampled = clock.getAsLong();
        // Neither the queue nor its transaction may read Bukkit or permission providers.
        BooleanSupplier valid = () -> clock.getAsLong() - sampled < WRITE_WINDOW && current(request);
        try {
            scheduler.runEntity(request.target, () -> onTarget(request, networkRank, role, actor, valid),
                    () -> failure(request, CHANGED));
        } catch (RuntimeException failure) {
            failure(request, CHANGED);
        }
    }

    private void onTarget(Request request, Predicate<String> networkRank, PunishmentPolicy.Role actorRole,
                          Actor actor, BooleanSupplier valid) {
        final int targetPower;
        try {
            if (!valid.getAsBoolean() || !request.target.isOnline()) {
                failure(request, CHANGED);
                return;
            }
            var policy = new PunishmentPolicy(configs.file(PunishmentPolicy.FILE));
            targetPower = policy.role(node -> request.target.hasPermission(node) || networkRank.test(node),
                    request.target.isOp(), false).power();
        } catch (RuntimeException | LinkageError failure) {
            failure(request, "Target rank could not be checked. Try again.");
            return;
        }
        if (actorRole.power() <= targetPower) {
            failure(request, "Target is equally or more highly ranked than you.");
            return;
        }
        try {
            if (!valid.getAsBoolean()) {
                failure(request, CHANGED);
                return;
            }
            dispatch(request, actor, new Target(request.targetId, request.target.getName(), request.targetLease), valid);
        } catch (RuntimeException | LinkageError failure) {
            onActor(request, () -> storageFailure(request, failure));
        }
    }

    private void dispatch(Request request, Actor actor, Target target, BooleanSupplier valid) {
        var change = new Change(request.operation, actor, target, request.action, request.duration.toMillis(),
                request.text.reason(), request.text.evidence());
        applyReviewed(request.target, change, valid).whenComplete((count, error) ->
                onActor(request, () -> receipt(request, change, count, error)));
    }

    CompletableFuture<Integer> applyReviewed(Player target, Change change, BooleanSupplier current) {
        var action = change.action();
        var backend = action.movement() ? movementBackend : action.ban() ? banBackend : muteBackend;
        return backend.mutate(target, change, current);
    }

    private void receipt(Request request, Change change, Integer count, Throwable failure) {
        if (failure != null) {
            storageFailure(request, failure);
            return;
        }
        finish(request, () -> {
            if (!enabled(request.action) || !permitted(request.sender, request.action)) return;
            String name = change.target.name();
            if (change.action == Action.UNBAN_IP) {
                messages.sendRaw(request.sender, count == 0 ? "<muted>No active IP ban has that reference.</muted>"
                        : "<lime>IP ban revoked.</lime> <muted>The original and revocation remain in the audit.</muted>", Map.of());
            } else if (change.revoking()) {
                messages.send(request.sender, count == 0 ? "moderation.none-active" : "moderation.revoked",
                        Map.of("player", name, "amount", count));
            } else {
                messages.send(request.sender, "moderation.applied", Map.of("player", name,
                        "type", change.action.description,
                        "duration", DurationParser.describe(change.durationMillis)));
                messages.sendRaw(request.sender, "<muted>Audit reference</muted> <body><reference></body>",
                        Map.of("reference", change.operation));
            }
        });
    }

    private void storageFailure(Request request, Throwable failure) {
        Throwable cause = failure;
        while (cause instanceof CompletionException wrapped && wrapped.getCause() != null) cause = wrapped.getCause();
        final String problem;
        if (cause instanceof ModerationDeniedException known) {
            problem = known.getMessage();
        } else {
            LOGGER.warning("Regional punishment request " + request.operation + " was not confirmed (" + cause.getClass().getSimpleName() + ").");
            problem = request.action.ip() ? "IP ban change not confirmed. Check the IP ban audit before retrying. Reference " + request.operation
                    : "Change not confirmed. Check the punishment history before retrying. Reference " + request.operation;
        }
        finish(request, () -> {
            if (enabled(request.action) && permitted(request.sender, request.action)) deny(request.sender, problem);
        });
    }

    private void failure(Request request, String problem) {
        onActor(request, () -> finish(request, () -> {
            if (enabled(request.action) && permitted(request.sender, request.action)) deny(request.sender, problem);
        }));
    }

    private boolean enabled(Action action) {
        if (closed || action.ip() && !RegionalIpBanAccess.enabled(configs)) return false;
        var module = configs.file(action.module().configurationFile());
        return module.getBoolean("enabled", true) && module.getBoolean("commands." + action.label, true);
    }

    private static boolean permitted(CommandSender sender, Action action) {
        return (sender instanceof Player || sender instanceof ConsoleCommandSender || sender instanceof RemoteConsoleCommandSender)
                && sender.hasPermission(action.commandPermission()) && sender.hasPermission(action.permission);
    }

    private boolean current(Request request) {
        return reserved(request) && clock.getAsLong() - request.deadline < 0 && configs.revision() == request.revision
                && enabled(request.action) && actorCurrent(request)
                && (request.target == null || request.targetStamp.equals(staff.authority(request.targetId))
                && ownership.authority(request.targetId).filter(request.targetLease::equals).isPresent());
    }

    private boolean actorCurrent(Request request) {
        return !closed && (request.player == null || request.actorStamp.equals(staff.authority(request.actorId))
                && ownership.authority(request.actorId).filter(request.actorLease::equals).isPresent());
    }

    private void onActor(Request request, Runnable action) {
        Runnable rejected = () -> release(request);
        Runnable guarded = () -> {
            try {
                if (!reserved(request) || !actorCurrent(request)) {
                    rejected.run();
                    return;
                }
                action.run();
            } catch (RuntimeException | LinkageError failure) {
                storageFailure(request, failure);
            }
        };
        try {
            if (request.player == null) scheduler.runGlobal(guarded, rejected);
            else scheduler.runEntity(request.player, guarded, rejected);
        } catch (RuntimeException failure) {
            rejected.run();
        }
    }

    private void finish(Request request, Runnable reply) {
        if (release(request) && actorCurrent(request)) reply.run();
    }

    private synchronized boolean reserve(Request request) {
        return !closed && pending.size() < MAX_PENDING && pending.putIfAbsent(request.actorId, request) == null;
    }

    private synchronized boolean reserved(Request request) {
        return !closed && pending.get(request.actorId) == request;
    }

    private synchronized boolean release(Request request) {
        return pending.remove(request.actorId, request);
    }

    synchronized void retire(UUID actor) {
        pending.remove(actor);
    }

    @Override public synchronized void close() {
        closed = true;
        pending.clear();
    }

    private void deny(CommandSender sender, String problem) {
        messages.send(sender, "moderation.denied", Map.of("problem", problem));
    }

    @FunctionalInterface
    interface Backend {
        CompletableFuture<Integer> mutate(Player target, Change change, BooleanSupplier current);
    }

    @FunctionalInterface
    interface OfflineTargetLookup {
        CompletableFuture<Optional<OfflineTarget>> find(String account);
    }

    record Actor(UUID id, String name, FencedPlayerWrite authority) implements RegionalRestrictionStore.Binding { }
    record Target(UUID id, String name, FencedPlayerWrite authority) { }
    record OfflineTarget(UUID id, String name) { }

    record Change(UUID operation, Actor actor, Target target, Action action, long durationMillis,
                  String reason, String evidence, RegionalPunishmentStore.PresetReview preset) {
        Change(UUID operation, Actor actor, Target target, Action action, long durationMillis, String reason, String evidence) {
            this(operation, actor, target, action, durationMillis, reason, evidence, null);
        }

        PunishmentType type() { return action.type; }
        boolean revoking() { return action.revoking(); }
    }

    enum Action {
        MUTE("mute", PunishmentType.MUTE, "Mute", "/mute <player> [reason] [--evidence notes]"),
        TEMPORARY("tempmute", PunishmentType.TEMP_MUTE, "Temporary mute",
                "/tempmute <player> <duration> [reason] [--evidence notes]"),
        REVOKE("unmute", null, "", "/unmute <player> <audit reason>"),
        BAN("ban", PunishmentType.BAN, "Ban", "/ban <player> [reason] [--evidence notes]"),
        TEMP_BAN("tempban", PunishmentType.TEMP_BAN, "Temporary ban",
                "/tempban <player> <duration> [reason] [--evidence notes]"),
        WARN("warn", PunishmentType.WARN, "Warning", ""),
        KICK("kick", PunishmentType.KICK, "Kick", ""),
        BLACKLIST("blacklist", PunishmentType.BLACKLIST, "Blacklist", ""),
        UNBAN("unban", null, "", "/unban <player> <audit reason>"),
        IP_BAN("banip", null, "IP ban", "/banip <online-player> <duration|permanent> <reason> [--evidence notes]",
                "essentialsdx.punish.action.ip_ban"),
        UNBAN_IP("unbanip", null, "", "/unbanip <ban-reference-UUID> <audit reason>"),
        FREEZE("freeze", PunishmentType.FREEZE, "Freeze", "/freeze <player> [reason] [--evidence notes]"),
        UNFREEZE("unfreeze", null, "", "/unfreeze <player> <audit reason>"),
        JAIL("jail", PunishmentType.JAIL, "Jail", "/jail <player> [reason] [--evidence notes]"),
        UNJAIL("unjail", null, "", "/unjail <player> <audit reason>");

        private final String label;
        private final PunishmentType type;
        private final String permission;
        private final String description;
        private final String usage;

        Action(String label, PunishmentType type, String description, String usage) {
            this(label, type, description, usage,
                    type == null ? "essentialsdx.punish.action.revoke" : PunishmentPolicy.actionPermission(type));
        }

        Action(String label, PunishmentType type, String description, String usage, String permission) {
            this.label = label;
            this.type = type;
            this.permission = permission;
            this.description = description;
            this.usage = usage;
        }

        boolean revoking() { return this == REVOKE || this == UNBAN || this == UNBAN_IP || this == UNFREEZE || this == UNJAIL; }
        boolean ip() { return this == IP_BAN || this == UNBAN_IP; }
        boolean hasDuration() { return this == IP_BAN || this == TEMPORARY || this == TEMP_BAN; }
        boolean ban() { return ip() || this == UNBAN || type != null && type.banLike(); }
        boolean jail() { return this == JAIL || this == UNJAIL; }
        boolean movement() { return jail() || this == FREEZE || this == UNFREEZE; }
        String subject() {
            if (movement()) return jail() ? "jail restriction" : "freeze";
            return ban() ? "ban" : "mute";
        }
        Module module() { return ip() ? Module.IP_BANS : Module.MODERATION; }
        String commandPermission() {
            return COMMAND_PERMISSION + switch (this) {
                case UNFREEZE -> FREEZE.label;
                case UNJAIL -> JAIL.label;
                default -> label;
            };
        }
    }

    private record Request(UUID operation, Action action, CommandSender sender, Player player,
                           UUID actorId, Object actorStamp, FencedPlayerWrite actorLease,
                           Player target, UUID targetId, Object targetStamp, FencedPlayerWrite targetLease,
                           Duration duration, RegionalKickCommands.Text text, long revision, long deadline) { }
}

