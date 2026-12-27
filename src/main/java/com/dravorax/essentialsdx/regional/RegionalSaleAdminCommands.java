package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Bounded diagnostics and explicitly reviewed cancellation; never grants items or credit. */
final class RegionalSaleAdminCommands implements AutoCloseable {
    private static final String STATUS = "essentialsdx.regional.status";
    private static final String STORAGE = "essentialsdx.admin.storage";
    private static final String CANCEL = "essentialsdx.admin.storage.cancel";
    private static final UUID CONSOLE = new UUID(0, 0);
    private static final int PAGE_SIZE = 20;
    private static final int MAX_PAGE = 10_001;
    private static final long REVIEW_WINDOW = TimeUnit.SECONDS.toNanos(60);
    private static final long AUTHORIZATION_WINDOW = TimeUnit.SECONDS.toNanos(1);
    private static final String USAGE = "/edx storage pending [page] | transaction <UUID> | audit <UUID>"
            + " | cancel <UUID> <reason>";

    private final JavaPlugin plugin;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final RegionalSaleStore store;
    private final PlayerWriteQueue writes;
    private final Function<UUID, Object> authority;
    private final BooleanSupplier enabled;
    private final Predicate<UUID> cancellationAllowed;
    private final LongSupplier clock;
    private final Semaphore capacity = new Semaphore(16);
    private final ConcurrentHashMap<UUID, Request> pending = new ConcurrentHashMap<>();
    private volatile Review review;
    private volatile boolean closed;

    RegionalSaleAdminCommands(JavaPlugin plugin, PlatformScheduler scheduler, MessageService messages,
                             RegionalSaleStore store, PlayerWriteQueue writes, Function<UUID, Object> authority,
                             BooleanSupplier enabled, Predicate<UUID> cancellationAllowed) {
        this(plugin, scheduler, messages, store, writes, authority, enabled, cancellationAllowed, System::nanoTime);
    }

    RegionalSaleAdminCommands(JavaPlugin plugin, PlatformScheduler scheduler, MessageService messages,
                             RegionalSaleStore store, PlayerWriteQueue writes, Function<UUID, Object> authority,
                             BooleanSupplier enabled, Predicate<UUID> cancellationAllowed, LongSupplier clock) {
        this.plugin = plugin;
        this.scheduler = scheduler;
        this.messages = messages;
        this.store = store;
        this.writes = writes;
        this.authority = authority;
        this.enabled = enabled;
        this.cancellationAllowed = cancellationAllowed;
        this.clock = clock;
    }

    /** Receives the complete /edx argument list, including the leading storage word. */
    boolean execute(CommandContext context) {
        if (!context.lowerArgument(0).equals("storage")) return false;
        CommandSender sender = context.sender();
        if (!active()) return true;
        if (!permitted(sender, false)) {
            messages.send(sender, "error.no-permission");
            return true;
        }
        String action = context.lowerArgument(1);
        try {
            switch (action) {
                case "", "pending" -> {
                    if (context.arguments().length > 3 || action.isEmpty() && context.arguments().length != 1)
                        throw new Usage(USAGE);
                    int page = context.arguments().length < 3 ? 1 : page(context.argument(2));
                    Request request = begin(sender, false);
                    if (request != null) read(request, () -> store.pendingPage(page, PAGE_SIZE), records -> {
                        long pages = Math.max(1L, records.total() / PAGE_SIZE + (records.total() % PAGE_SIZE == 0 ? 0 : 1));
                        title(sender, "Pᴇɴᴅɪɴɢ sᴀʟᴇs");
                        line(sender, "Page", page + " / " + pages + " · " + records.total() + " unresolved");
                        if (records.records().isEmpty()) line(sender, "No sales on this page", "Nothing changed.");
                        records.records().stream().limit(PAGE_SIZE).forEach(sale -> line(sender, sale.id().toString(),
                                sale.playerName() + " · " + sale.state() + " · " + sale.amount().toPlainString()));
                        line(sender, "Inspect", "/edx storage transaction <UUID>");
                    });
                }
                case "transaction", "audit" -> {
                    if (context.arguments().length != 3) throw new Usage("/edx storage " + action + " <UUID>");
                    UUID saleId = uuid(context.argument(2));
                    Request request = begin(sender, false);
                    if (request == null) break;
                    if (action.equals("transaction")) read(request, () -> store.review(saleId), sale -> {
                        title(sender, "Sᴀʟᴇ ᴛʀᴀɴsᴀᴄᴛɪᴏɴ");
                        if (sale.isPresent()) show(sender, sale.orElseThrow());
                        else line(sender, "Not recorded", "An absent record does not prove the player's inventory is intact.");
                    });
                    else read(request, () -> store.recoveryAudits(saleId, PAGE_SIZE), audits -> {
                        title(sender, "Sᴀʟᴇ ᴀᴜᴅɪᴛ · ʟᴀᴛᴇsᴛ 20");
                        line(sender, "Sale", saleId);
                        if (audits.isEmpty()) line(sender, "No cancellation audit found", "No balance or inventory inference can be made.");
                        audits.stream().limit(PAGE_SIZE).forEach(event -> {
                            line(sender, "Cancellation", event.actorName() + " · " + Instant.ofEpochMilli(event.createdAt()));
                            line(sender, "Actor / audit", event.actor() + " / " + event.id());
                            line(sender, "Reason", event.reason());
                        });
                    });
                }
                case "cancel" -> cancel(context);
                default -> throw new Usage(USAGE);
            }
        } catch (Usage problem) {
            notice(sender, problem.getMessage());
        }
        return true;
    }

    List<String> suggestions(CommandContext context) {
        if (!active() || !permitted(context.sender(), false)) return List.of();
        if (context.arguments().length == 2 && context.lowerArgument(0).equals("storage")) {
            return context.sender() instanceof ConsoleCommandSender && permitted(context.sender(), true)
                    ? List.of("pending", "transaction", "audit", "cancel") : List.of("pending", "transaction", "audit");
        }
        return List.of();
    }

    private void cancel(CommandContext context) {
        CommandSender sender = context.sender();
        if (!(sender instanceof ConsoleCommandSender) || !permitted(sender, true)) {
            notice(sender, "Cancellation requires the worker console and essentialsdx.admin.storage.cancel. Nothing changed.");
            return;
        }
        if (context.arguments().length < 4) throw new Usage("/edx storage cancel <UUID> <reason>");
        UUID saleId = uuid(context.argument(2));
        if (context.lowerArgument(3).equals("confirm")) {
            if (context.arguments().length != 5) throw new Usage("/edx storage cancel <UUID> confirm <review-token>");
            UUID token = uuid(context.argument(4));
            Request request = begin(sender, true);
            if (request == null) return;
            Review selected = consume(sender, saleId, token);
            if (selected == null) {
                request.close();
                notice(sender, "Review this exact sale again with /edx storage cancel <UUID> <reason>. Tokens expire after 60 seconds and can be used once.");
                return;
            }
            long authorizedAt = clock.getAsLong();
            BooleanSupplier guard = () -> current(request) && clock.getAsLong() - authorizedAt < AUTHORIZATION_WINDOW
                    && !expired(selected.expires) && cancellationAllowed.test(selected.sale.player());
            try {
                writes.submit(selected.sale.player(), () -> {
                    if (!guard.getAsBoolean()) throw new IllegalStateException("Cancellation guard changed");
                    return store.cancelReviewed(selected.sale, request.actorId, request.actorName, selected.reason, guard);
                }).whenComplete((changed, failure) -> {
                    if (failure != null) failed(request, failure);
                    else reply(request, () -> {
                        title(sender, Boolean.TRUE.equals(changed) ? "Cᴀɴᴄᴇʟʟᴀᴛɪᴏɴ ᴀᴜᴅɪᴛᴇᴅ" : "Cᴀɴᴄᴇʟʟᴀᴛɪᴏɴ ɴᴏᴛ ᴀᴘᴘʟɪᴇᴅ");
                        line(sender, Boolean.TRUE.equals(changed) ? "Cancelled" : "No cancellation applied", saleId);
                        notice(sender, "No items or money were granted, removed or returned. Keep the audit and reconcile the original inventory separately.");
                    });
                });
            } catch (RuntimeException failure) { failed(request, failure); }
            return;
        }
        String reason = context.joinedFrom(3).strip();
        if (reason.length() < 8 || reason.length() > 240 || reason.codePoints().anyMatch(Character::isISOControl))
            throw new Usage("Use an audit reason of 8–240 characters without control characters.");
        Request request = begin(sender, true);
        if (request == null) return;
        read(request, () -> store.review(saleId), found -> {
            RegionalSaleStore.Review sale = found.orElse(null);
            if (sale == null || !List.of("DEBIT_INTENT", "REVIEW").contains(sale.state())) {
                notice(sender, "Only an unresolved DEBIT_INTENT or REVIEW sale can be reviewed for cancellation. Nothing changed.");
                return;
            }
            if (!store.isOriginWorker(sale)) {
                notice(sender, "Review this cancellation on the origin worker " + sale.worker() + '.');
                return;
            }
            if (!cancellationAllowed.test(sale.player())) {
                notice(sender, "The player must be offline and have no active sale on the origin worker. Nothing changed.");
                return;
            }
            Review offered = new Review(UUID.randomUUID(), sender, sale, reason, clock.getAsLong() + REVIEW_WINDOW);
            review = offered;
            title(sender, "Rᴇᴠɪᴇᴡ ᴄᴀɴᴄᴇʟʟᴀᴛɪᴏɴ");
            show(sender, sale);
            line(sender, "Audit reason", reason);
            notice(sender, "Warning: the original inventory debit may already have happened. Cancellation never restores items or grants credit. Only confirm after independently reconciling the inventory and payment.");
            messages.sendRaw(sender, "<lime>Confirm within 60 seconds: /edx storage cancel <sale> confirm <token></lime>",
                    Map.of("sale", sale.id(), "token", offered.token));
        });
    }

    private synchronized Review consume(CommandSender sender, UUID saleId, UUID token) {
        Review selected = review;
        review = null;
        return selected != null && selected.sender == sender && selected.sale.id().equals(saleId)
                && selected.token.equals(token) && !expired(selected.expires) ? selected : null;
    }

    private Request begin(CommandSender sender, boolean cancellation) {
        if (!active() || !permitted(sender, cancellation)) return null;
        Player player = sender instanceof Player candidate ? candidate : null;
        UUID actor = player == null ? CONSOLE : player.getUniqueId();
        Object stamp = player == null ? null : authority.apply(actor);
        if (player != null && (!player.isOnline() || stamp == null)) {
            notice(sender, "Your worker session changed. Try again after your transfer finishes.");
            return null;
        }
        if (!capacity.tryAcquire()) {
            notice(sender, "Storage administration is busy. No action started; try again shortly.");
            return null;
        }
        Request request = new Request(sender, actor, sender.getName(), stamp, cancellation);
        if (pending.putIfAbsent(actor, request) != null) {
            capacity.release();
            notice(sender, "Your previous storage action is still running. Wait for it to finish.");
            return null;
        }
        if (!active()) { request.close(); return null; }
        return request;
    }

    private <T> void read(Request request, Supplier<T> operation, Consumer<T> response) {
        try {
            scheduler.runAsync(() -> {
                try {
                    if (!current(request)) { request.close(); return; }
                    T result = operation.get();
                    reply(request, () -> response.accept(result));
                } catch (RuntimeException failure) { failed(request, failure); }
            }, request::close);
        } catch (RuntimeException failure) { failed(request, failure); }
    }

    private void failed(Request request, Throwable failure) {
        plugin.getLogger().warning("Regional sale administration failed (" + failure.getClass().getSimpleName()
                + "); inspect the sale record before retrying a mutation.");
        reply(request, () -> notice(request.sender, "Storage action could not be confirmed. No automatic refund or credit was attempted. Inspect the sale/audit before reviewing again."));
    }

    private void reply(Request request, Runnable response) {
        Runnable delivery = () -> {
            try {
                if (current(request) && permitted(request.sender, request.cancellation)
                        && (!(request.sender instanceof Player player) || player.isOnline())) response.run();
            } finally { request.close(); }
        };
        try {
            if (request.sender instanceof Player player) scheduler.runEntity(player, delivery, request::close);
            else scheduler.runGlobal(delivery, request::close);
        } catch (RuntimeException failure) { request.close(); }
    }

    private boolean current(Request request) {
        return active() && !request.finished.get() && pending.get(request.actorId) == request
                && (request.stamp == null || request.stamp.equals(authority.apply(request.actorId)));
    }

    private boolean active() { return !closed && enabled.getAsBoolean(); }
    private boolean expired(long expires) { return clock.getAsLong() - expires >= 0; }
    private static boolean permitted(CommandSender sender, boolean cancellation) {
        return sender.hasPermission(STATUS) && sender.hasPermission(STORAGE)
                && (!cancellation || sender.hasPermission(CANCEL));
    }

    private void show(CommandSender sender, RegionalSaleStore.Review sale) {
        line(sender, "Sale ID", sale.id());
        line(sender, "Player", sale.playerName() + " / " + sale.player());
        line(sender, "Amount / state", sale.amount().toPlainString() + " / " + sale.state());
        line(sender, "Origin worker", sale.worker());
        line(sender, "Created (UTC)", Instant.ofEpochMilli(sale.createdAt()));
        line(sender, "Lease / session", sale.token() + " / " + sale.session());
    }

    private void title(CommandSender sender, String text) {
        messages.sendRaw(sender, "<orange><bold><title></bold></orange>", Map.of("title", text));
    }

    private void line(CommandSender sender, String label, Object value) {
        messages.sendRaw(sender, "<gray><label>:</gray> <white><value></white>", Map.of("label", label, "value", value));
    }

    private void notice(CommandSender sender, String text) {
        messages.sendRaw(sender, "<gray><detail></gray>", Map.of("detail", text));
    }

    private static int page(String raw) {
        try {
            int page = Integer.parseInt(raw);
            if (page >= 1 && page <= MAX_PAGE) return page;
        } catch (NumberFormatException ignored) { }
        throw new Usage("Pending-sale page must be a whole number from 1 to " + MAX_PAGE + '.');
    }

    private static UUID uuid(String raw) {
        try {
            UUID value = UUID.fromString(raw);
            if (value.toString().equalsIgnoreCase(raw)) return value;
        } catch (IllegalArgumentException ignored) { }
        throw new Usage("Use a full UUID, including its hyphens.");
    }

    @Override public void close() {
        closed = true;
        review = null;
        pending.values().forEach(Request::close);
    }

    private final class Request implements AutoCloseable {
        final CommandSender sender;
        final UUID actorId;
        final String actorName;
        final Object stamp;
        final boolean cancellation;
        final AtomicBoolean finished = new AtomicBoolean();
        Request(CommandSender sender, UUID actorId, String actorName, Object stamp, boolean cancellation) {
            this.sender = sender;
            this.actorId = actorId;
            this.actorName = actorName;
            this.stamp = stamp;
            this.cancellation = cancellation;
        }
        @Override public void close() {
            if (finished.compareAndSet(false, true) && pending.remove(actorId, this)) capacity.release();
        }
    }

    private record Review(UUID token, CommandSender sender, RegionalSaleStore.Review sale, String reason, long expires) { }
    private static final class Usage extends RuntimeException {
        private static final long serialVersionUID = 1L;
        Usage(String message) { super(message); }
    }
}
