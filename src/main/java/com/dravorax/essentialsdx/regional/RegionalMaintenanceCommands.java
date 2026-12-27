package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.access.AccessRepository;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.command.CommandRegistry;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

/** Shared login policy controls. Bukkit permission and player reads run on the sender's owner. */
final class RegionalMaintenanceCommands implements AutoCloseable {
    static final String FILE = "modules/maintenance/config.yml";
    static final String PERMISSION = "essentialsdx.command.maintenance";
    private static final UUID CONSOLE = new UUID(0, 0);
    private static final String USAGE = "/maintenance status | list | on/off [reason] | allow/remove <IGN or UUID>";
    private static final int MAX_PENDING = 128;
    private static final long READ_TIMEOUT_SECONDS = 7;
    private static final long WRITE_WINDOW = TimeUnit.SECONDS.toNanos(1);
    private static final Logger LOGGER = Logger.getLogger("EssentialsDX");
    private static final List<String> ACTIONS = List.of("status", "list", "on", "off", "allow", "remove");

    private final ConfigurationManager configs;
    private final MessageService messages;
    private final PlatformScheduler scheduler;
    private final Backend backend;
    private final LongSupplier clock;
    private final Map<UUID, Request> pending = new HashMap<>();
    private volatile boolean closed;

    RegionalMaintenanceCommands(ConfigurationManager configs, MessageService messages, PlatformScheduler scheduler, Backend backend) {
        this(configs, messages, scheduler, backend, System::nanoTime);
    }

    RegionalMaintenanceCommands(ConfigurationManager configs, MessageService messages, PlatformScheduler scheduler,
                                Backend backend, LongSupplier clock) {
        this.configs = configs;
        this.messages = messages;
        this.scheduler = scheduler;
        this.backend = backend;
        this.clock = clock;
    }

    void install(CommandRegistry commands) {
        commands.register("maintenance", PERMISSION, Module.MAINTENANCE, this::execute, this::suggestions);
    }

    boolean execute(CommandContext context) {
        var sender = context.sender();
        if (!permitted(sender)) {
            messages.send(sender, "error.no-permission");
            return true;
        }
        String action = context.arguments().length == 0 ? "status" : context.lowerArgument(0);
        switch (action) {
            case "status" -> {
                if (context.arguments().length > 1) usage(sender);
                else dispatch(sender, false, (request, current) -> backend.status(request.actor, current),
                        state -> showStatus(sender, state));
            }
            case "list" -> {
                if (context.arguments().length != 1) usage(sender);
                else dispatch(sender, false, (request, current) -> backend.list(request.actor, current),
                        allowlist -> showList(sender, allowlist));
            }
            case "on", "off" -> setMode(context, action.equals("on"));
            case "allow", "remove" -> editAllowlist(context, action.equals("allow"));
            default -> usage(sender);
        }
        return true;
    }

    List<String> suggestions(CommandContext context) {
        // Suggestions need no SQL or visibility-sensitive list of other players.
        return context.arguments().length <= 1 && permitted(context.sender()) ? ACTIONS : List.of();
    }

    private void setMode(CommandContext context, boolean active) {
        var sender = context.sender();
        String reason = context.arguments().length == 1 ? "Server maintenance" : context.joinedFrom(1).strip();
        if (reason.isEmpty() || reason.length() > 1000 || reason.codePoints().anyMatch(Character::isISOControl)) {
            notice(sender, "Use a reason of 1–1000 characters without control characters.");
            return;
        }
        dispatch(sender, true, (request, current) -> {
            var actor = request.actor;
            boolean allowedInFile = actor.ign != null && configuredAllows(configs.file(FILE)).contains(actor.id, actor.ign);
            return backend.setMode(actor, request.reference, active, reason, allowedInFile, current);
        }, change -> {
            String mode = active ? "ON" : "OFF";
            if (!change.changed()) {
                notice(sender, "Maintenance is already " + mode + " with that reason.");
                return;
            }
            messages.sendRaw(sender, "<lime><bold>Mᴀɪɴᴛᴇɴᴀɴᴄᴇ <mode> sᴀᴠᴇᴅ</bold></lime><newline>"
                            + "<gray>Existing players stay online. <policy></gray>",
                    Map.of("mode", mode, "policy", active ? "New logins require an allowlist entry." : "New logins can resume."));
        });
    }

    private void editAllowlist(CommandContext context, boolean allowed) {
        var sender = context.sender();
        if (context.arguments().length != 2) { usage(sender); return; }
        String input = context.argument(1);
        var id = exactUuid(input);
        if (id == null && !AccessRepository.validPlayerName(input)) {
            notice(sender, "Enter an exact in-game name or a full UUID. Names are case-insensitive.");
            return;
        }
        String key = id == null ? input.toLowerCase(Locale.ROOT) : id.toString();
        dispatch(sender, true, (request, current) -> backend.editAllowlist(request.actor, request.reference, key, allowed, current),
                change -> {
                    if (!change.changed()) {
                        notice(sender, "The saved allowlist already has that access state for " + input + ".");
                        return;
                    }
                    messages.sendRaw(sender, "<lime><bold>Mᴀɪɴᴛᴇɴᴀɴᴄᴇ ᴀᴄᴄᴇss sᴀᴠᴇᴅ</bold></lime><newline>"
                                    + "<gray><target> <result></gray>",
                            Map.of("target", input, "result", allowed ? "can join during maintenance."
                                    : "was removed from the saved allowlist. File entries are managed separately."));
                });
    }

    private void showStatus(CommandSender sender, RegionalMaintenanceStore.State state) {
        messages.sendRaw(sender, "<aqua><bold>Mᴀɪɴᴛᴇɴᴀɴᴄᴇ</bold></aqua> <body>· <state></body><newline>"
                        + "<gray><reason></gray>",
                Map.of("state", state.active() ? "ON" : "OFF", "reason", state.reason()));
    }

    private void showList(CommandSender sender, RegionalMaintenanceStore.Allowlist allowlist) {
        var configured = configuredAllows(configs.file(FILE));
        messages.sendRaw(sender, "<aqua><bold>Mᴀɪɴᴛᴇɴᴀɴᴄᴇ Aʟʟᴏᴡʟɪsᴛ</bold></aqua><newline>"
                        + "<gray>Saved across workers · <names> names / <uuids> UUIDs<newline>"
                        + "Configured on this worker · <file_names> names / <file_uuids> UUIDs</gray>",
                Map.of("names", allowlist.nameCount(), "uuids", allowlist.uuidCount(),
                        "file_names", configured.names.size(), "file_uuids", configured.uuids.size()));
        var names = allowlist.names();
        if (names.isEmpty()) notice(sender, "No saved in-game names. Use /maintenance allow <IGN>.");
        for (int i = 0; i < names.size(); i += 12) {
            messages.sendRaw(sender, "<body><entries></body>",
                    Map.of("entries", String.join(", ", names.subList(i, Math.min(i + 12, names.size())))));
        }
        if (allowlist.nameCount() > names.size()) {
            notice(sender, "Showing the first " + names.size() + " saved names.");
        }
    }

    private boolean permitted(CommandSender sender) {
        if (closed || !(sender instanceof Player || sender instanceof ConsoleCommandSender || sender instanceof RemoteConsoleCommandSender))
            return false;
        var config = configs.file(FILE);
        return config.getBoolean("enabled", true) && config.getBoolean("commands.maintenance", true) && sender.hasPermission(PERMISSION);
    }

    private <T> void dispatch(CommandSender sender, boolean write,
                              BiFunction<Request, BooleanSupplier, CompletableFuture<T>> submit, Consumer<T> success) {
        long revision = configs.revision();
        Player player = sender instanceof Player p ? p : null;
        UUID id = player == null ? CONSOLE : player.getUniqueId();
        if (player != null) backend.activate(player);
        Object session = player == null ? null : backend.session(id);
        if (player != null && (session == null || !player.isOnline() || !backend.owns(id))) {
            notice(sender, "Your worker session is still changing. Try again shortly.");
            return;
        }
        if (configs.revision() != revision || !permitted(sender)) {
            notice(sender, "Maintenance configuration or access changed. Run the command again.");
            return;
        }

        var request = new Request(new Actor(id, sender.getName(), player == null ? null : player.getName(), session),
                revision, UUID.randomUUID());
        if (!reserve(request)) {
            messages.send(sender, "antiabuse.slow-down");
            return;
        }
        long sampled = clock.getAsLong();
        BooleanSupplier valid = () -> current(request) && (!write || clock.getAsLong() - sampled < WRITE_WINDOW);
        CompletableFuture<T> result;
        try {
            result = submit.apply(request, valid);
            if (!write) result = result.copy().orTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (RuntimeException failure) {
            result = CompletableFuture.failedFuture(failure);
        }
        result.whenComplete((value, failure) -> {
            Runnable rejected = () -> release(request);
            Runnable reply = () -> {
                try {
                    if (!current(request) || player != null && (!player.isOnline() || !backend.owns(id)) || !permitted(sender)) return;
                    if (failure == null) success.accept(value);
                    else failed(sender, request, write, failure);
                } finally { release(request); }
            };
            try {
                if (player == null) scheduler.runGlobal(reply, rejected);
                else scheduler.runEntity(player, reply, rejected);
            } catch (RuntimeException rejectedTask) { rejected.run(); }
        });
    }

    private void failed(CommandSender sender, Request request, boolean write, Throwable error) {
        Throwable cause = error;
        while (cause instanceof CompletionException wrapped && wrapped.getCause() != null) cause = wrapped.getCause();
        if (cause instanceof ModerationDeniedException denied) {
            notice(sender, denied.getMessage());
            return;
        }
        LOGGER.warning("Regional maintenance request " + request.reference + " was not confirmed (" + cause.getClass().getSimpleName() + ")");
        notice(sender, write ? "Change not confirmed. Check /maintenance status or list before retrying. Reference " + request.reference
                : "Maintenance storage could not be read. Try again shortly.");
    }

    private boolean current(Request request) {
        return reserved(request) && configs.revision() == request.configRevision
                && (request.actor.session == null || request.actor.session.equals(backend.session(request.actor.id)));
    }

    private synchronized boolean reserve(Request request) {
        return !closed && pending.size() < MAX_PENDING && pending.putIfAbsent(request.actor.id, request) == null;
    }

    private synchronized boolean reserved(Request request) {
        return !closed && pending.get(request.actor.id) == request;
    }

    private synchronized void release(Request request) { pending.remove(request.actor.id, request); }

    synchronized void retire(UUID player) { pending.remove(player); }

    @Override public synchronized void close() {
        closed = true;
        pending.clear();
    }

    private void usage(CommandSender sender) { messages.send(sender, "error.invalid-arguments", Map.of("usage", USAGE)); }

    private void notice(CommandSender sender, String message) {
        messages.sendRaw(sender, "<yellow><message></yellow>", Map.of("message", message));
    }

    private static UUID exactUuid(String value) {
        if (value.length() != 36) return null;
        try {
            var candidate = UUID.fromString(value);
            return candidate.toString().equalsIgnoreCase(value) ? candidate : null;
        } catch (IllegalArgumentException invalid) { return null; }
    }

    static ConfiguredAllows configuredAllows(YamlConfiguration file) {
        Set<String> names = file.getStringList("allowed-names").stream().filter(AccessRepository::validPlayerName)
                .map(name -> name.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
        Set<UUID> uuids = file.getStringList("allowed-uuids").stream().map(RegionalMaintenanceCommands::exactUuid)
                .filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());
        return new ConfiguredAllows(names, uuids);
    }

    record ConfiguredAllows(Set<String> names, Set<UUID> uuids) {
        boolean contains(UUID player, String name) {
            return uuids.contains(player) || name != null && names.contains(name.toLowerCase(Locale.ROOT));
        }
    }
    record Actor(UUID id, String name, String ign, Object session) { }
    private record Request(Actor actor, long configRevision, UUID reference) { }

    interface Backend {
        default void activate(Player player) { }
        /** Pure worker-generation snapshot, safe to read while the store holds SQL locks. */
        Object session(UUID id);
        /** Sampled only on the command sender's owner. */
        boolean owns(UUID id);
        CompletableFuture<RegionalMaintenanceStore.State> status(Actor actor, BooleanSupplier current);
        CompletableFuture<RegionalMaintenanceStore.Allowlist> list(Actor actor, BooleanSupplier current);
        CompletableFuture<RegionalMaintenanceStore.Change> setMode(Actor actor, UUID operationId, boolean active,
                                                                    String reason, boolean configuredSelfAllowed,
                                                                    BooleanSupplier current);
        CompletableFuture<RegionalMaintenanceStore.Change> editAllowlist(Actor actor, UUID operationId, String nameOrUuid,
                                                                          boolean allowed, BooleanSupplier current);
    }
}

