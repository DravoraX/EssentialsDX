package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Inspect an ambiguous native kit operation and abandon it after explicit console review. */
final class RegionalKitRecoveryCommands implements AutoCloseable {
    private static final String ROUTE = "kit-storage";
    private static final String STATUS = "essentialsdx.regional.status";
    private static final String INSPECT = "essentialsdx.kits.review";
    private static final String ABANDON = "essentialsdx.kits.review.abandon";
    private static final String USAGE = "/edx kit-storage pending <player-uuid> | audit <delivery-uuid>"
            + " | abandon <player-uuid> <reason>";
    private static final String ABANDON_USAGE = "/edx kit-storage abandon <player-uuid> <reason>";
    private static final UUID CONSOLE = new UUID(0, 0);
    private static final long REVIEW_WINDOW = TimeUnit.SECONDS.toNanos(60);
    private static final long WRITE_WINDOW = TimeUnit.SECONDS.toNanos(1);

    private final JavaPlugin plugin;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final RegionalKitStore store;
    private final PlayerWriteQueue writes;
    private final Function<UUID, Object> authority;
    private final BooleanSupplier enabled;
    private final Predicate<UUID> abandonAllowed;
    private final String workerId;
    private final LongSupplier clock;
    private final Semaphore capacity = new Semaphore(16);
    private final ConcurrentHashMap<UUID, Request> pending = new ConcurrentHashMap<>();
    private final AtomicReference<Review> review = new AtomicReference<>();
    private volatile boolean closed;

    RegionalKitRecoveryCommands(JavaPlugin plugin, PlatformScheduler scheduler, MessageService messages,
                                RegionalKitStore store, PlayerWriteQueue writes, Function<UUID, Object> authority,
                                BooleanSupplier enabled, Predicate<UUID> abandonAllowed, String workerId) {
        this(plugin, scheduler, messages, store, writes, authority, enabled, abandonAllowed, workerId, System::nanoTime);
    }

    RegionalKitRecoveryCommands(JavaPlugin plugin, PlatformScheduler scheduler, MessageService messages,
                                RegionalKitStore store, PlayerWriteQueue writes, Function<UUID, Object> authority,
                                BooleanSupplier enabled, Predicate<UUID> abandonAllowed, String workerId, LongSupplier clock) {
        this.plugin = plugin;
        this.scheduler = scheduler;
        this.messages = messages;
        this.store = store;
        this.writes = writes;
        this.authority = authority;
        this.enabled = enabled;
        this.abandonAllowed = abandonAllowed;
        this.workerId = workerId;
        this.clock = clock;
    }

    boolean execute(CommandContext context) {
        if (!context.lowerArgument(0).equals(ROUTE)) return false;
        CommandSender sender = context.sender();
        if (!active()) return true;
        if (!canInspect(sender)) {
            messages.send(sender, "error.no-permission");
            return true;
        }
        try {
            switch (context.lowerArgument(1)) {
                case "pending", "audit" -> inspect(context);
                case "abandon" -> abandon(context);
                default -> notice(sender, USAGE);
            }
        } catch (Usage invalid) {
            notice(sender, invalid.getMessage());
        }
        return true;
    }

    List<String> suggestions(CommandContext context) {
        if (!active() || !context.lowerArgument(0).equals(ROUTE) || context.arguments().length != 2
                || !canInspect(context.sender())) return List.of();
        return canAbandon(context.sender()) ? List.of("pending", "audit", "abandon") : List.of("pending", "audit");
    }

    private void inspect(CommandContext context) {
        if (context.arguments().length != 3) throw new Usage(USAGE);
        UUID id = uuid(context.argument(2));
        CommandSender sender = context.sender();
        Request request = begin(sender, false);
        if (request == null) return;
        if (context.lowerArgument(1).equals("pending")) {
            read(request, () -> store.pending(id), answer -> {
                title(sender, "Kɪᴛ ᴅᴇʟɪᴠᴇʀʏ");
                line(sender, "Player", id);
                if (answer.isPresent()) show(sender, answer.orElseThrow());
                else notice(sender, "No unresolved Regional kit delivery is recorded for this player.");
            });
        } else {
            read(request, () -> store.abandonment(id), answer -> {
                title(sender, "Kɪᴛ ᴅᴇʟɪᴠᴇʀʏ ᴀᴜᴅɪᴛ");
                line(sender, "Delivery", id);
                if (answer.isEmpty()) {
                    notice(sender, "No abandonment audit is recorded for this kit operation.");
                    return;
                }
                var audited = answer.orElseThrow();
                line(sender, "Player", audited.player());
                line(sender, "Origin worker", audited.worker());
                if (audited.xpLevels() > 0) line(sender, "Reviewed XP levels", audited.xpLevels());
                else line(sender, "Quarantined stacks", audited.quarantinedStacks());
                line(sender, "Reason", audited.reason());
            });
        }
    }

    private void abandon(CommandContext context) {
        CommandSender sender = context.sender();
        if (!canAbandon(sender)) {
            notice(sender, "Abandonment requires the local worker console and " + ABANDON + '.');
            return;
        }
        if (context.arguments().length < 4) throw new Usage(ABANDON_USAGE);
        UUID player = uuid(context.argument(2));
        if (context.lowerArgument(3).equals("confirm")) {
            if (context.arguments().length != 5)
                throw new Usage("/edx kit-storage abandon <player-uuid> confirm <review-token>");
            confirm(sender, player, uuid(context.argument(4)));
            return;
        }
        String reason = context.joinedFrom(3).strip();
        if (reason.length() < 8 || reason.length() > 240 || reason.codePoints().anyMatch(Character::isISOControl))
            throw new Usage("Supply an audit reason of 8–240 characters without control characters.");
        Request request = begin(sender, true);
        if (request == null) return;
        review.set(null);
        read(request, () -> store.pending(player), answer -> {
            if (answer.isEmpty()) {
                notice(sender, "No unresolved Regional kit delivery is recorded for this player.");
                return;
            }
            var delivery = answer.orElseThrow();
            if (!workerId.equals(delivery.worker())) {
                line(sender, "Run the review on the origin worker", delivery.worker());
                return;
            }
            if (!abandonAllowed.test(player)) {
                notice(sender, "The player must be offline on the origin worker with no active kit operation.");
                return;
            }
            UUID token = UUID.randomUUID();
            Review offered = new Review(sender, delivery, reason, token, clock.getAsLong());
            review.set(offered);
            if (!active()) { review.compareAndSet(offered, null); return; }
            title(sender, "Rᴇᴠɪᴇᴡ ᴋɪᴛ ᴀʙᴀɴᴅᴏɴᴍᴇɴᴛ");
            line(sender, "Player", player);
            show(sender, delivery);
            line(sender, "Reason", reason);
            if (delivery.kind() == RegionalKitStore.NativeKind.EXPERIENCE) {
                notice(sender, "Confirmation abandons the XP upgrade and releases the transfer hold. "
                        + "The player's XP and kit tier stay as they are.");
            } else notice(sender, "Confirmation quarantines every reserved original stack and its proposed remainder. "
                        + "The delivery stops blocking transfers. Native inventory and balance stay as they are.");
            messages.sendRaw(sender, "<lime>Confirm within 60 seconds with /edx kit-storage abandon <player> confirm <token></lime>",
                    Map.of("player", player, "token", token));
        });
    }

    private void confirm(CommandSender sender, UUID player, UUID token) {
        Request request = begin(sender, true);
        if (request == null) return;
        Review stored = review.getAndSet(null);
        if (stored == null || stored.sender() != sender || !stored.delivery().player().equals(player)
                || !stored.token().equals(token) || expired(stored)) {
            finish(request);
            notice(sender, "Start a new review. Confirmation is single-use and expires after 60 seconds.");
            return;
        }
        long acknowledged = clock.getAsLong();
        BooleanSupplier guard = () -> current(request) && !expired(stored)
                && clock.getAsLong() - acknowledged < WRITE_WINDOW && abandonAllowed.test(player);
        try {
            writes.submit(player, () -> guard.getAsBoolean()
                        && store.abandonReviewed(stored.delivery(), stored.reason(), guard))
                    .whenComplete((changed, problem) -> {
                        if (problem != null) failed(request, problem);
                        else reply(request, () -> {
                            if (Boolean.TRUE.equals(changed)) {
                                title(sender, "Kɪᴛ ᴀʙᴀɴᴅᴏɴᴍᴇɴᴛ ᴀᴜᴅɪᴛᴇᴅ");
                                if (stored.delivery().kind() == RegionalKitStore.NativeKind.EXPERIENCE) {
                                    line(sender, "XP upgrade", stored.delivery().operation());
                                    notice(sender, "The reviewed XP upgrade no longer blocks transfers. No XP was restored.");
                                } else {
                                    line(sender, "Delivery", stored.delivery().operation());
                                    notice(sender, "Reserved stacks were quarantined and this delivery no longer blocks transfers.");
                                }
                            } else notice(sender, "Abandonment was not applied. Review the current kit operation and player status again.");
                        });
                    });
        } catch (RuntimeException failure) {
            failed(request, failure);
        }
    }

    private boolean expired(Review stored) {
        return clock.getAsLong() - stored.created() >= REVIEW_WINDOW;
    }

    private Request begin(CommandSender sender, boolean abandon) {
        Player player = sender instanceof Player live ? live : null;
        UUID actor = player == null ? CONSOLE : player.getUniqueId();
        Object stamp = player == null ? null : authority.apply(actor);
        if (player != null && (!player.isOnline() || stamp == null)) {
            notice(sender, "Your worker session changed. Try again after your transfer finishes.");
            return null;
        }
        if (!active() || !permitted(sender, abandon)) return null;
        if (!capacity.tryAcquire()) {
            notice(sender, "Kit recovery is busy. Try again shortly.");
            return null;
        }
        Request request = new Request(actor, sender, stamp, abandon);
        if (pending.putIfAbsent(actor, request) != null) {
            capacity.release();
            notice(sender, "Wait for your previous kit recovery request to finish.");
            return null;
        }
        if (active()) return request;
        finish(request);
        return null;
    }

    private <T> void read(Request request, Supplier<T> operation, Consumer<T> response) {
        try {
            scheduler.runAsync(() -> {
                try {
                    if (!current(request)) { finish(request); return; }
                    T result = operation.get();
                    reply(request, () -> response.accept(result));
                } catch (RuntimeException failure) {
                    failed(request, failure);
                }
            }, () -> finish(request));
        } catch (RuntimeException failure) {
            failed(request, failure);
        }
    }

    private void reply(Request request, Runnable response) {
        Runnable deliver = () -> {
            try {
                if (current(request) && permitted(request.sender, request.abandon)
                        && (!(request.sender instanceof Player player) || player.isOnline())) response.run();
            } finally {
                finish(request);
            }
        };
        try {
            if (request.sender instanceof Player player) scheduler.runEntity(player, deliver, () -> finish(request));
            else scheduler.runGlobal(deliver, () -> finish(request));
        } catch (RuntimeException failure) {
            finish(request);
        }
    }

    private void failed(Request request, Throwable failure) {
        plugin.getLogger().warning("Regional kit recovery could not be confirmed (" + failure.getClass().getSimpleName() + ").");
        reply(request, () -> notice(request.sender, "Kit recovery could not be confirmed. Check the pending delivery and audit before trying again."));
    }

    private void finish(Request request) {
        if (pending.remove(request.actor, request)) capacity.release();
    }

    void retire(UUID player) {
        Request request = pending.get(player);
        if (request != null) request.retired = true;
    }

    private boolean current(Request request) {
        return active() && !request.retired && pending.get(request.actor) == request
                && (request.stamp == null || request.stamp.equals(authority.apply(request.actor)));
    }

    private boolean active() { return !closed && enabled.getAsBoolean(); }

    private static boolean permitted(CommandSender sender, boolean abandon) {
        return canInspect(sender) && (!abandon || canAbandon(sender));
    }

    private static boolean canInspect(CommandSender sender) {
        return sender.hasPermission(STATUS) && sender.hasPermission(INSPECT);
    }

    private static boolean canAbandon(CommandSender sender) {
        return sender instanceof ConsoleCommandSender && !(sender instanceof RemoteConsoleCommandSender)
                && sender.hasPermission(ABANDON);
    }

    private void show(CommandSender sender, RegionalKitStore.Pending delivery) {
        line(sender, delivery.kind() == RegionalKitStore.NativeKind.EXPERIENCE ? "XP upgrade" : "Delivery", delivery.operation());
        line(sender, "Origin worker", delivery.worker());
    }

    private void title(CommandSender sender, String value) {
        messages.sendRaw(sender, "<aqua><bold><title></bold></aqua>", Map.of("title", value));
    }

    private void line(CommandSender sender, String label, Object value) {
        messages.sendRaw(sender, "<muted><label></muted> <body><value></body>", Map.of("label", label, "value", value));
    }

    private void notice(CommandSender sender, String text) {
        messages.sendRaw(sender, "<body><detail></body>", Map.of("detail", text));
    }

    private static UUID uuid(String raw) {
        try {
            UUID id = UUID.fromString(raw);
            if (id.toString().equalsIgnoreCase(raw)) return id;
        } catch (IllegalArgumentException ignored) { }
        throw new Usage("Use a full UUID including the hyphens.");
    }

    @Override public void close() {
        closed = true;
        review.set(null);
        pending.values().forEach(this::finish);
    }

    private static final class Request {
        final UUID actor;
        final CommandSender sender;
        final Object stamp;
        final boolean abandon;
        volatile boolean retired;

        Request(UUID actor, CommandSender sender, Object stamp, boolean abandon) {
            this.actor = actor;
            this.sender = sender;
            this.stamp = stamp;
            this.abandon = abandon;
        }
    }

    private record Review(CommandSender sender, RegionalKitStore.Pending delivery, String reason, UUID token, long created) { }

    private static final class Usage extends RuntimeException {
        private static final long serialVersionUID = 1L;
        Usage(String detail) { super(detail); }
    }
}
