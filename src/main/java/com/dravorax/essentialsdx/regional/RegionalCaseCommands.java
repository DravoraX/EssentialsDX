package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.command.CommandRegistry;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.CasePage;
import com.dravorax.essentialsdx.moderation.CaseRecord;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;

/** Commands share the regional case store with the menu, with owner-thread admission for each stage. */
final class RegionalCaseCommands implements AutoCloseable {
    private static final String CASE_CONFIG = "modules/moderation/cases.yml";
    private static final String CASE_PERMISSION = "essentialsdx.command.cases";
    private static final String REPORT_PERMISSION = "essentialsdx.command.report";
    private static final String MANAGE = "essentialsdx.cases.manage";
    private static final UUID CONSOLE = new UUID(0, 0);
    private static final int MAX_PENDING = 128;
    private static final int MAX_PAGE = 10_001;
    private static final long WRITE_WINDOW = TimeUnit.SECONDS.toNanos(1);
    private static final long READ_TIMEOUT_SECONDS = 7;
    private static final Pattern PLAYER_NAME = Pattern.compile("[a-zA-Z0-9_]{1,16}");
    private static final List<String> EDITS = List.of("assign", "note", "evidence", "appeal", "close", "reopen");
    private static final Set<String> STATUSES = Set.of("OPEN", "CLOSED", "ALL");
    private static final String CHANGED = "Your session or configuration changed. Try the command again.";

    private final ConfigurationManager configs;
    private final MessageService messages;
    private final PlatformScheduler scheduler;
    private final Backend backend;
    private final Menu menu;
    private final LongSupplier nanoTime;
    private final Map<UUID, Request> pending = new HashMap<>();
    private volatile boolean closed;

    RegionalCaseCommands(ConfigurationManager configs, MessageService messages, PlatformScheduler scheduler,
                         Backend backend, Menu menu) {
        this(configs, messages, scheduler, backend, menu, System::nanoTime);
    }

    RegionalCaseCommands(ConfigurationManager configs, MessageService messages, PlatformScheduler scheduler,
                         Backend backend, Menu menu, LongSupplier nanoTime) {
        this.configs = configs;
        this.messages = messages;
        this.scheduler = scheduler;
        this.backend = backend;
        this.menu = menu;
        this.nanoTime = nanoTime;
    }

    void install(CommandRegistry registry) {
        registry.register("report", REPORT_PERMISSION, Module.MODERATION, this::report);
        registry.register("cases", CASE_PERMISSION, Module.MODERATION, this::cases, this::suggestions);
    }

    boolean report(CommandContext context) {
        if (!access(context, "report", REPORT_PERMISSION, false, true)) return true;
        if (context.arguments().length < 2) {
            notice(context, "/report <player> <reason> · Include what happened and where.");
            return true;
        }
        String name = context.argument(0);
        if (!PLAYER_NAME.matcher(name).matches()) {
            messages.send(context.sender(), "error.player-not-found", Map.of("player", name));
            return true;
        }
        String reason = context.joinedFrom(1).strip();
        if (reason.length() < 8 || !validText(reason, 1_000)) {
            notice(context, "Use a clear reason of 8–1000 characters without control characters.");
            return true;
        }
        var request = begin(context, "report", REPORT_PERMISSION, false);
        if (request == null) return true;
        process(request, Stage.READ_THEN_CONTINUE, () -> backend.resolveTarget(context, name), target -> {
            if (target == null) {
                release(request);
                messages.send(context.sender(), "error.player-not-found", Map.of("player", name));
                return;
            }
            if (request.actor.actorId.equals(target)) {
                release(request);
                notice(context, "Choose another player to report.");
                return;
            }
            var limits = configs.file(CASE_CONFIG);
            int maximum = Math.clamp(limits.getInt("report-rate-limit.maximum", 3), 1, 100);
            long windowMillis = Math.clamp(limits.getLong("report-rate-limit.window-seconds", 60), 1, 86_400) * 1_000;
            long now = System.currentTimeMillis();
            var report = new CaseRecord(request.reference, target, request.actor.actorId, request.actor.actorName,
                    reason, "OPEN", "", "", "", now, now, 1);
            var current = freshWrite(request);
            process(request, Stage.WRITE, () -> backend.report(request.actor, report, maximum, windowMillis, current),
                    saved -> messages.sendRaw(context.sender(), "<lime><bold>Rᴇᴘᴏʀᴛ sᴀᴠᴇᴅ</bold></lime><newline>"
                            + "<gray>Case ID <white><id></white><newline>Staff will review your report.</gray>",
                            Map.of("id", saved.id())));
        });
        return true;
    }

    boolean cases(CommandContext context) {
        if (!access(context, "cases", CASE_PERMISSION, false, true)) return true;
        String action = context.arguments().length == 0
                ? (context.sender() instanceof Player && menu.enabled() ? "gui" : "list") : context.lowerArgument(0);
        try {
            switch (action) {
                case "gui" -> open(context);
                case "list" -> list(context);
                case "view", "audit" -> show(context, action);
                case "assign", "note", "evidence", "appeal", "close", "reopen" -> edit(context, action);
                default -> notice(context, "/cases [gui|list|view|audit|assign|note|evidence|appeal|close|reopen]");
            }
        } catch (Usage failure) {
            notice(context, failure.getMessage());
        }
        return true;
    }

    private void open(CommandContext context) {
        if (!(context.sender() instanceof Player player)) {
            messages.send(context.sender(), "error.players-only");
            return;
        }
        if (!menu.enabled()) {
            notice(context, "The case menu is disabled in modules/moderation/case-menu.yml. Use /cases list.");
            return;
        }
        String usage = "/cases gui [page] [open|closed|all]";
        requireSize(context, 3, usage);
        int page = page(context, usage);
        String status = context.arguments().length < 3 ? "OPEN" : context.argument(2).toUpperCase(Locale.ROOT);
        if (!STATUSES.contains(status)) throw new Usage(usage);
        backend.activate(player);
        if (!backend.owns(player.getUniqueId()) || backend.session(player.getUniqueId()) == null) {
            notice(context, CHANGED);
            return;
        }
        menu.open(player, status, page);
    }

    private void list(CommandContext context) {
        String usage = "/cases list [page]";
        requireSize(context, 2, usage);
        int page = page(context, usage);
        var request = begin(context, "cases", CASE_PERMISSION, false);
        if (request == null) return;
        process(request, Stage.READ, () -> backend.page(request.actor, "OPEN", page, 10, () -> current(request)), records -> {
            title(context, "Oᴘᴇɴ ᴄᴀsᴇs · " + (page + 1));
            if (records.entries().isEmpty()) line(context, "No open cases on this page", "Use /cases view <case-id> for a closed case.");
            for (var record : records.entries()) line(context, record.id().toString(), record.reason());
        });
    }

    private void show(CommandContext context, String action) {
        String usage = "/cases " + action + " <full-case-id>";
        requireSize(context, 2, usage);
        UUID id = uuid(context.argument(1), usage);
        var request = begin(context, "cases", CASE_PERMISSION, false);
        if (request == null) return;
        if (action.equals("view")) {
            process(request, Stage.READ, () -> backend.get(request.actor, id, () -> current(request)), record -> {
                if (record.isEmpty()) notice(context, "Case not found.");
                else showRecord(context, record.orElseThrow());
            });
            return;
        }
        process(request, Stage.READ, () -> backend.eventPage(request.actor, id, 0, 20, () -> current(request)), events -> {
            title(context, "Cᴀsᴇ ᴀᴜᴅɪᴛ · ʟᴀᴛᴇsᴛ 20");
            if (events.entries().isEmpty()) line(context, "No audit events", "Check the full case ID.");
            for (var event : events.entries()) {
                line(context, event.sequence() + " · " + event.action() + " · " + event.actorName()
                        + " · " + Instant.ofEpochMilli(event.createdAt()), event.detail());
            }
        });
    }

    private void showRecord(CommandContext context, CaseRecord record) {
        title(context, "Cᴀsᴇ · " + record.status());
        line(context, "ID", record.id().toString());
        line(context, "Subject UUID", record.targetId().toString());
        line(context, "Reporter", record.reporterName());
        line(context, "Reason", record.reason());
        line(context, "Assigned staff UUID", record.assignee().isEmpty() ? "Unassigned" : record.assignee());
        line(context, "Evidence", record.evidence().isEmpty() ? "Not supplied" : record.evidence());
        line(context, "Appeal reference", record.appeal().isEmpty() ? "Not supplied" : record.appeal());
        line(context, "Created (UTC)", Instant.ofEpochMilli(record.createdAt()).toString());
        line(context, "Revision", Integer.toString(record.revision()));
        line(context, "Audit", "/cases audit " + record.id());
    }

    private void edit(CommandContext context, String action) {
        if (!access(context, "cases", CASE_PERMISSION, true, true)) return;
        boolean assign = action.equals("assign");
        String usage = "/cases " + action + " <full-case-id>" + (assign ? " [staff-UUID]" : " <audit note or reference>");
        UUID id = uuid(context.argument(1), usage);
        String detail = context.joinedFrom(2).strip();
        if (assign) {
            requireSize(context, 3, usage);
            if (!detail.isEmpty()) uuid(detail, usage);
        } else if (!validText(detail, action.equals("evidence") ? 2_000 : 1_000)
                || (action.equals("close") || action.equals("reopen")) && detail.length() < 8) {
            throw new Usage(usage);
        }
        var request = begin(context, "cases", CASE_PERMISSION, true);
        if (request == null) return;
        String value = assign && detail.isEmpty() ? request.actor.actorId.toString() : detail;
        process(request, Stage.READ_THEN_CONTINUE, () -> backend.get(request.actor, id, () -> current(request)), found -> {
            if (found.isEmpty()) {
                release(request);
                notice(context, "Case not found.");
                return;
            }
            int revision = found.orElseThrow().revision();
            var current = freshWrite(request);
            process(request, Stage.WRITE, () -> backend.edit(request.actor, id, revision,
                    action.toUpperCase(Locale.ROOT), value, current), saved -> {
                title(context, "Cᴀsᴇ ᴜᴘᴅᴀᴛᴇ sᴀᴠᴇᴅ");
                line(context, saved.id().toString(), "Revision " + saved.revision() + " · Previous details remain in the audit.");
            });
        });
    }

    List<String> suggestions(CommandContext context) {
        if (!access(context, "cases", CASE_PERMISSION, false, false)) return List.of();
        if (context.arguments().length == 3 && context.lowerArgument(0).equals("gui")
                && context.sender() instanceof Player && menu.enabled()) return List.of("open", "closed", "all");
        if (context.arguments().length > 1) return List.of();
        var suggestions = new ArrayList<String>();
        if (context.sender() instanceof Player && menu.enabled()) suggestions.add("gui");
        suggestions.addAll(List.of("list", "view", "audit"));
        if (context.sender().hasPermission(MANAGE)) suggestions.addAll(EDITS);
        return suggestions;
    }

    private Request begin(CommandContext context, String command, String permission, boolean manage) {
        long revision = configs.revision();
        if (!access(context, command, permission, manage, true)) return null;
        Player player = context.sender() instanceof Player actor ? actor : null;
        UUID actorId = player == null ? CONSOLE : player.getUniqueId();
        if (player != null) backend.activate(player);
        Object session = player == null ? null : backend.session(actorId);
        var request = new Request(context, player, new Admission(actorId, context.sender().getName(), session),
                command, permission, manage, revision, UUID.randomUUID());
        if ((player != null && (session == null || !backend.owns(actorId))) || configs.revision() != revision) {
            notice(context, CHANGED);
            return null;
        }
        if (!reserve(request)) {
            messages.send(context.sender(), "antiabuse.slow-down");
            return null;
        }
        messages.sendRaw(context.sender(), "<gray>Processing case request…</gray>");
        return request;
    }

    private boolean access(CommandContext context, String command, String permission, boolean manage, boolean explain) {
        if (closed) return false;
        var sender = context.sender();
        if (!(sender instanceof Player || sender instanceof ConsoleCommandSender || sender instanceof RemoteConsoleCommandSender)) {
            if (explain) notice(context, "Use your player account or the server console for case commands.");
            return false;
        }
        if (!context.sender().hasPermission(permission) || manage && !context.sender().hasPermission(MANAGE)) {
            if (explain) messages.send(context.sender(), "error.no-permission");
            return false;
        }
        var module = configs.file(Module.MODERATION.configurationFile());
        if (!module.getBoolean("enabled", true)) {
            if (explain) messages.send(context.sender(), "error.module-disabled", Map.of("module", "moderation"));
            return false;
        }
        if (!module.getBoolean("commands." + command, true)) {
            if (explain) messages.send(context.sender(), "error.command-disabled",
                    Map.of("command", command, "file", Module.MODERATION.configurationFile()));
            return false;
        }
        if (configs.file(CASE_CONFIG).getBoolean("enabled", true)) return true;
        if (explain) notice(context, "Cases are disabled. Review " + CASE_CONFIG + " and its enabled setting.");
        return false;
    }

    private synchronized boolean reserve(Request request) {
        return !closed && pending.size() < MAX_PENDING && pending.putIfAbsent(request.actor.actorId, request) == null;
    }

    private synchronized void release(Request request) {
        pending.remove(request.actor.actorId, request);
    }

    private synchronized boolean pending(Request request) {
        return pending.get(request.actor.actorId) == request;
    }

    private boolean current(Request request) {
        return !closed && pending(request) && configs.revision() == request.revision
                && (request.player == null || request.actor.session.equals(backend.session(request.actor.actorId)));
    }

    private BooleanSupplier freshWrite(Request request) {
        // Sample Bukkit permissions on the actor owner. SQL receives only a short-lived
        // generation/configuration check with no platform or SDK interaction.
        long sampled = nanoTime.getAsLong();
        return () -> nanoTime.getAsLong() - sampled < WRITE_WINDOW && current(request);
    }

    private <T> void process(Request request, Stage stage, Supplier<CompletableFuture<T>> work, Consumer<T> next) {
        CompletableFuture<T> promise;
        try {
            promise = work.get();
            // A read or identity lookup cannot commit data. Time out the caller's copy only.
            if (stage != Stage.WRITE) promise = promise.copy().orTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (RuntimeException failure) {
            promise = CompletableFuture.failedFuture(failure);
        }
        promise.whenComplete((value, error) -> {
            Runnable discard = () -> release(request);
            Runnable reply = () -> {
                try {
                    if (!current(request) || request.player != null && !backend.owns(request.actor.actorId)
                            || !access(request.context, request.command, request.permission, request.manage, false)) {
                        discard.run();
                        return;
                    }
                    if (error != null || stage != Stage.READ_THEN_CONTINUE) release(request);
                    if (error != null) failure(request, stage, error);
                    else next.accept(value);
                } catch (RuntimeException failure) {
                    release(request);
                    Bukkit.getLogger().warning("EssentialsDX regional case response " + request.reference
                            + " failed (" + failure.getClass().getSimpleName() + ")");
                }
            };
            if (request.player == null) scheduler.runGlobal(reply, discard);
            else scheduler.runEntity(request.player, reply, discard);
        });
    }

    private void failure(Request request, Stage stage, Throwable error) {
        Throwable cause = error;
        while (cause instanceof CompletionException wrapped && wrapped.getCause() != null) cause = wrapped.getCause();
        if (cause instanceof ModerationDeniedException denied) {
            notice(request.context, denied.getMessage());
            return;
        }
        Bukkit.getLogger().warning("EssentialsDX regional case request " + request.reference
                + " was not confirmed (" + cause.getClass().getSimpleName() + ")");
        notice(request.context, (stage == Stage.WRITE
                ? "Case update could not be confirmed. Check the case inbox before retrying. Reference "
                : "Could not read case information. Try again. Reference ") + request.reference);
    }

    private static void requireSize(CommandContext context, int maximum, String usage) {
        if (context.arguments().length > maximum) throw new Usage(usage);
    }

    private static int page(CommandContext context, String usage) {
        if (context.arguments().length < 2) return 0;
        try {
            int page = Integer.parseInt(context.argument(1));
            if (page >= 1 && page <= MAX_PAGE) return page - 1;
        } catch (NumberFormatException ignored) {
            // Use the same argument message for malformed or out-of-range pages.
        }
        throw new Usage(usage);
    }

    private static UUID uuid(String value, String usage) {
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equalsIgnoreCase(value)) return id;
        } catch (IllegalArgumentException ignored) {
            // UUID.fromString accepts shortened components. Require the full form.
        }
        throw new Usage(usage);
    }

    private static boolean validText(String text, int maximum) {
        return !text.isBlank() && text.length() <= maximum && text.codePoints().noneMatch(Character::isISOControl);
    }

    private void notice(CommandContext context, String message) {
        messages.sendRaw(context.sender(), "<yellow><message></yellow>", Map.of("message", message));
    }

    private void title(CommandContext context, String title) {
        messages.sendRaw(context.sender(), "<aqua><bold><title></bold></aqua>", Map.of("title", title));
    }

    private void line(CommandContext context, String label, String value) {
        messages.sendRaw(context.sender(), "<white><label></white><newline><gray>  <value></gray>",
                Map.of("label", label, "value", value));
    }

    synchronized void retire(UUID player) {
        pending.remove(player);
    }

    @Override
    public synchronized void close() {
        closed = true;
        pending.clear();
    }

    record Admission(UUID actorId, String actorName, Object session) { }

    interface Backend {
        default void activate(Player player) { }
        default boolean owns(UUID actorId) { return true; }
        /** Thread-safe local worker generation snapshot. */
        Object session(UUID actorId);
        CompletableFuture<UUID> resolveTarget(CommandContext context, String name);
        CompletableFuture<CaseRecord> report(Admission actor, CaseRecord draft, int maximum,
                                             long windowMillis, BooleanSupplier current);
        CompletableFuture<Optional<CaseRecord>> get(Admission actor, UUID id, BooleanSupplier current);
        CompletableFuture<CasePage<CaseRecord>> page(Admission actor, String status, int page, int size,
                                                     BooleanSupplier current);
        CompletableFuture<CasePage<CaseRecord.Event>> eventPage(Admission actor, UUID id, int page, int size,
                                                                BooleanSupplier current);
        CompletableFuture<CaseRecord> edit(Admission actor, UUID id, int expectedRevision,
                                           String action, String detail, BooleanSupplier current);
    }

    interface Menu {
        boolean enabled();
        void open(Player player, String status, int page);
    }

    private enum Stage { READ, READ_THEN_CONTINUE, WRITE }
    private record Request(CommandContext context, Player player, Admission actor, String command, String permission,
                           boolean manage, long revision, UUID reference) { }
    private static final class Usage extends RuntimeException {
        Usage(String message) { super(message, null, false, false); }
    }
}
