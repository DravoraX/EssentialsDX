package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.command.CommandRegistry;
import com.dravorax.essentialsdx.command.StaffCommands;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.integration.LuckPermsRanks;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.PunishmentPolicy;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;

/** Delegates reviewed commands on the target's current worker without elevating the target. */
final class RegionalSudoCommands implements AutoCloseable {
    static final String PERMISSION = "essentialsdx.command.sudo";
    private static final String CONFIG = "modules/staff/config.yml";
    private static final String NAMESPACE = "essentialsdx:";
    private static final UUID CONSOLE = new UUID(0, 0);
    private static final long REQUEST_WINDOW = TimeUnit.SECONDS.toNanos(5);
    private static final long APPROVAL_WINDOW = TimeUnit.SECONDS.toNanos(1);

    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final CommandRegistry commands;
    private final Function<UUID, ?> authority;
    private final Predicate<Player> admitted;
    private final BiPredicate<Player, String> commandAllowed;
    private final LongSupplier clock;
    private final Logger logger;
    private final ConcurrentHashMap<UUID, Request> requests = new ConcurrentHashMap<>();
    private final Semaphore slots = new Semaphore(128);
    private volatile boolean closed;

    RegionalSudoCommands(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                         CommandRegistry commands, Function<UUID, ?> authority, Predicate<Player> admitted,
                         BiPredicate<Player, String> commandAllowed, LongSupplier clock, Logger logger) {
        this.configs = configs;
        this.scheduler = scheduler;
        this.messages = messages;
        this.commands = commands;
        this.authority = authority;
        this.admitted = admitted;
        this.commandAllowed = commandAllowed;
        this.clock = clock;
        this.logger = logger;
    }

    void install() {
        commands.register("sudo", PERMISSION, Module.STAFF, this::execute, this::suggest);
    }

    private List<String> suggest(CommandContext context) {
        if (context.arguments().length > 1) return List.of();
        var actor = context.sender() instanceof Player player ? player : null;
        if (actor != null && (authority.apply(actor.getUniqueId()) == null || !admitted.test(actor))) return List.of();
        return Bukkit.getOnlinePlayers().stream()
                .filter(target -> authority.apply(target.getUniqueId()) != null && admitted.test(target))
                .filter(target -> actor == null || actor != target && actor.canSee(target))
                .map(Player::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    boolean execute(CommandContext context) {
        var sender = context.sender();
        var actor = sender instanceof Player player ? player : null;
        if (!enabled() || !sender.hasPermission(PERMISSION) || (actor == null
                && !(sender instanceof ConsoleCommandSender) && !(sender instanceof RemoteConsoleCommandSender))) {
            messages.send(sender, "error.no-permission");
            return true;
        }
        if (context.arguments().length < 2) {
            messages.send(sender, "error.invalid-arguments", Map.of("usage", "/sudo <player> <command>"));
            return true;
        }
        String command = StaffCommands.reviewSudoCommand(context.joinedFrom(1), configs.file(CONFIG));
        String label = command == null ? null : commandRoot(command);
        if (label == null) {
            messages.send(sender, "staff.sudo-blocked");
            return true;
        }
        var access = commands.access(label).orElse(null);
        if (access == null || !label.equals(NAMESPACE + access.command()) || access.command().equals("edx")
                || access.command().equals("essentialsdx")) {
            messages.send(sender, "staff.sudo-blocked");
            return true;
        }

        UUID actorId = actor == null ? CONSOLE : actor.getUniqueId();
        var actorStamp = actor == null ? null : authority.apply(actorId);
        if (actor != null && (actorStamp == null || !admitted.test(actor))) {
            messages.send(sender, "error.action-recheck");
            return true;
        }
        String name = context.argument(0);
        var target = Bukkit.getPlayerExact(name);
        UUID targetId = target == null ? null : target.getUniqueId();
        var targetStamp = targetId == null ? null : authority.apply(targetId);
        if (targetStamp == null || actor != null && !actor.canSee(target)) {
            messages.send(sender, "error.player-not-found", Map.of("player", name));
            return true;
        }
        if (actorId.equals(targetId)) {
            messages.send(sender, "staff.sudo-self");
            return true;
        }

        var request = new Request(UUID.randomUUID(), sender, actor, actorId, actorStamp, target, targetId,
                targetStamp, command, label, configs.revision(), clock.getAsLong() + REQUEST_WINDOW);
        if (!slots.tryAcquire()) {
            messages.send(sender, "antiabuse.slow-down");
            return true;
        }
        if (closed || requests.putIfAbsent(actorId, request) != null) {
            slots.release();
            messages.send(sender, "antiabuse.slow-down");
            return true;
        }
        if (closed) { release(request); return true; }
        loadRank(request);
        return true;
    }

    private static String commandRoot(String command) {
        int end = command.indexOf(' ');
        String label = end < 0 ? command : command.substring(0, end);
        return label.startsWith(NAMESPACE) ? label : null;
    }

    private void loadRank(Request request) {
        try {
            if (!Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
                authorize(request, permission -> false);
                return;
            }
            LuckPermsRanks.load(request.targetId()).orTimeout(3, TimeUnit.SECONDS).whenComplete((rank, error) -> {
                if (error == null) onActor(request, () -> authorize(request, rank));
                else answer(request, "error.action-recheck", Map.of());
            });
        } catch (RuntimeException | LinkageError unavailable) {
            answer(request, "error.action-recheck", Map.of());
        }
    }

    private void authorize(Request request, Predicate<String> networkRank) {
        if (!current(request) || !actorAllowed(request)) {
            answer(request, "error.action-recheck", Map.of());
            return;
        }
        var policy = new PunishmentPolicy(configs.file(PunishmentPolicy.FILE));
        int power = policy.role(request.sender()::hasPermission, request.sender().isOp(), request.actor() == null).power();
        long approval = clock.getAsLong() + APPROVAL_WINDOW;
        scheduler.runEntity(request.target(), () -> dispatch(request, power, networkRank, approval),
                () -> answer(request, "error.action-recheck", Map.of()));
    }

    private void dispatch(Request request, int power, Predicate<String> networkRank, long approval) {
        var target = request.target();
        boolean started = false;
        try {
            if (!current(request) || clock.getAsLong() - approval >= 0 || !target.isOnline() || !admitted.test(target)) {
                answer(request, "error.action-recheck", Map.of());
                return;
            }
            var policy = new PunishmentPolicy(configs.file(PunishmentPolicy.FILE));
            int targetPower = policy.role(node -> target.hasPermission(node) || networkRank.test(node),
                    target.isOp(), false).power();
            if (targetPower >= power) {
                answer(request, "staff.sudo-rank", Map.of());
                return;
            }

            var access = commands.access(request.label()).orElse(null);
            if (access == null || !access.moduleEnabled() || !access.commandEnabled() || !target.hasPermission(access.permission())
                    || !commandAllowed.test(target, "/" + request.command())) {
                answer(request, "staff.sudo-target-denied", Map.of());
                return;
            }
            if (!current(request) || clock.getAsLong() - approval >= 0 || !admitted.test(target)) {
                answer(request, "error.action-recheck", Map.of());
                return;
            }
            audit(request, "DISPATCHING");
            started = true;
            boolean accepted = target.performCommand(request.command());
            audit(request, accepted ? "DISPATCHED" : "UNCONFIRMED");
            answer(request, accepted ? "staff.sudo-dispatched" : "staff.sudo-failed",
                    Map.of("player", target.getName(), "command", request.label()));
        } catch (RuntimeException | LinkageError failure) {
            if (started) {
                audit(request, "UNCONFIRMED");
                answer(request, "staff.sudo-failed", Map.of("player", target.getName()));
            } else answer(request, "error.action-recheck", Map.of());
        }
    }

    private boolean enabled() {
        var config = configs.file(CONFIG);
        return !closed && config.getBoolean("enabled", true) && config.getBoolean("commands.sudo", true);
    }

    private boolean current(Request request) {
        return requests.get(request.actorId()) == request && enabled()
                && configs.revision() == request.revision() && clock.getAsLong() - request.deadline() < 0
                && actorCurrent(request) && request.targetStamp().equals(authority.apply(request.targetId()));
    }

    private boolean actorCurrent(Request request) {
        return request.actor() == null || request.actorStamp().equals(authority.apply(request.actorId()));
    }

    private boolean actorAllowed(Request request) {
        var actor = request.actor();
        return request.sender().hasPermission(PERMISSION)
                && (actor == null || admitted.test(actor) && actor.canSee(request.target()));
    }

    private void answer(Request request, String key, Map<String, ?> values) {
        onActor(request, () -> {
            if (release(request) && enabled() && request.sender().hasPermission(PERMISSION)) {
                if (actorAllowed(request)) messages.send(request.sender(), key, values);
                else messages.send(request.sender(), "error.action-recheck");
            }
        });
    }

    private void onActor(Request request, Runnable action) {
        Runnable retired = () -> release(request);
        Runnable guarded = () -> {
            try {
                if (!closed && requests.get(request.actorId()) == request && actorCurrent(request)) action.run();
                else retired.run();
            } catch (RuntimeException | LinkageError unavailable) { retired.run(); }
        };
        try {
            if (request.actor() == null) scheduler.runGlobal(guarded, retired);
            else scheduler.runEntity(request.actor(), guarded, retired);
        } catch (RuntimeException | LinkageError unavailable) { retired.run(); }
    }

    private void audit(Request request, String outcome) {
        logger.info("Regional sudo " + outcome + " reference=" + request.id() + " actor=" + request.actorId()
                + " target=" + request.targetId() + " command=" + request.label());
    }

    void retire(UUID actor) {
        var request = requests.get(actor);
        if (request != null) release(request);
    }

    private boolean release(Request request) {
        if (!requests.remove(request.actorId(), request)) return false;
        slots.release();
        return true;
    }

    @Override public void close() {
        closed = true;
        requests.values().forEach(this::release);
    }

    private record Request(UUID id, CommandSender sender, Player actor, UUID actorId, Object actorStamp,
                           Player target, UUID targetId, Object targetStamp, String command, String label,
                           long revision, long deadline) { }
}
