package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.CaseRecord;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.moderation.ModerationRepository;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.bukkit.entity.Player;

/** Owner-thread authorization and bounded, asynchronous case storage. No report auto-punishes. */
public final class CaseCommands {
    private static final String FILE = "modules/moderation/cases.yml";
    private final ModerationRepository repository;
    private final ConfigurationManager configs;
    private final MessageService messages;
    private final PlatformScheduler scheduler;
    private final OfflinePlayerLookup lookup;
    private com.dravorax.essentialsdx.menu.CaseMenuController menu;
    private final Set<UUID> pending = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public CaseCommands(ModerationRepository repository, ConfigurationManager configs, MessageService messages,
                        PlatformScheduler scheduler) {
        this.repository = repository; this.configs = configs; this.messages = messages; this.scheduler = scheduler;
        lookup = new OfflinePlayerLookup(scheduler, configs, messages);
    }
    public void menu(com.dravorax.essentialsdx.menu.CaseMenuController menu) { this.menu = menu; }
    public boolean report(CommandContext context) {
        if (!enabled(context)) return true;
        if (context.arguments().length < 2) { usage(context, "/report <player> <reason> · Include what happened and where."); return true; }
        String reason = context.joinedFrom(1).strip();
        if (reason.length() < 8 || reason.length() > 1000 || reason.codePoints().anyMatch(Character::isISOControl)) {
            usage(context, "Use a clear reason of 8..1000 characters; reports are reviewed by staff."); return true;
        }
        lookup.resolve(context, context.argument(0), "moderation", "report", "essentialsdx.command.report", true, target -> {
            if (!enabled(context)) return;
            UUID actor = actor(context);
            if (actor.equals(target.getUniqueId())) { usage(context, "Choose another player to report."); return; }
            if (!begin(context)) return;
            long now = System.currentTimeMillis();
            CaseRecord report = new CaseRecord(UUID.randomUUID(), target.getUniqueId(), actor, context.sender().getName(), reason,
                    "OPEN", "", "", "", now, now, 1);
            var rate = configs.file(FILE);
            complete(context, repository.report(report, rate.getInt("report-rate-limit.maximum", 3),
                    rate.getLong("report-rate-limit.window-seconds", 60) * 1_000), result -> {
                messages.sendRaw(context.sender(), "<lime><bold>Rᴇᴘᴏʀᴛ sᴀᴠᴇᴅ</bold></lime><newline><gray>Case: <white><id></white><newline>Your report will be reviewed; no automatic punishment was issued.</gray>", Map.of("id", result.id()));
            });
            // Notifications are attached to the durable future by complete(), not to UI availability.
        });
        return true;
    }
    public boolean cases(CommandContext context) {
        if (!enabled(context)) return true;
        if (context.arguments().length == 0 && context.sender() instanceof Player player && menu != null && menu.enabled()) {
            menu.open(player); return true;
        }
        String action = context.arguments().length == 0 ? "list" : context.lowerArgument(0);
        if (action.equals("gui")) {
            if (!(context.sender() instanceof Player player)) { messages.send(context.sender(), "error.players-only"); return true; }
            if (menu == null || !menu.enabled()) { usage(context, "Case GUI disabled; review modules/moderation/case-menu.yml -> enabled. Use /cases list."); return true; }
            try {
                int page = context.argument(1).isEmpty() ? 1 : Integer.parseInt(context.argument(1));
                if (page < 1) throw new IllegalArgumentException();
                String status = context.argument(2).isEmpty() ? "OPEN" : context.argument(2).toUpperCase(Locale.ROOT);
                menu.open(player, status, page - 1);
            } catch (IllegalArgumentException invalid) { usage(context, "/cases gui [page] [open|closed|all]"); }
            return true;
        }
        if (!Set.of("list", "view", "audit", "assign", "note", "evidence", "appeal", "close", "reopen").contains(action)) {
            usage(context, "/cases [gui [page] [open|closed|all]|list [page]|view|audit|assign|note|evidence|appeal|close|reopen <case-id> [text]]"); return true;
        }
        if (!Set.of("list", "view", "audit").contains(action) && !context.sender().hasPermission("essentialsdx.cases.manage")) {
            messages.send(context.sender(), "error.no-permission"); return true;
        }
        try {
            if (action.equals("list")) {
                int page = context.argument(1).isEmpty() ? 1 : Integer.parseInt(context.argument(1));
                if (page < 1 || page > 10001) throw new IllegalArgumentException();
                if (!begin(context)) return true;
                complete(context, repository.cases(page - 1), cases -> {
                    title(context, "Oᴘᴇɴ ᴄᴀsᴇs · " + page);
                    if (cases.isEmpty()) line(context, "No open cases on this page", "Use /cases view <case-id> for a closed case.");
                    for (CaseRecord record : cases) line(context, record.id().toString(), record.reason());
                });
                return true;
            }
            UUID id = UUID.fromString(context.argument(1));
            if (action.equals("view")) {
                if (!begin(context)) return true;
                complete(context, repository.caseById(id), found -> {
                    if (found.isEmpty()) { usage(context, "Case not found."); return; }
                    var record = found.get(); title(context, "Cᴀsᴇ · " + record.status());
                    line(context, "ID", record.id().toString()); line(context, "Subject UUID", record.targetId().toString());
                    line(context, "Reporter", record.reporterName()); line(context, "Reason", record.reason());
                    line(context, "Assigned staff UUID", record.assignee().isEmpty() ? "Unassigned" : record.assignee());
                    line(context, "Evidence", record.evidence().isEmpty() ? "Not supplied" : record.evidence());
                    line(context, "Appeal reference", record.appeal().isEmpty() ? "Not supplied" : record.appeal());
                    line(context, "Created (UTC)", java.time.Instant.ofEpochMilli(record.createdAt()).toString());
                    line(context, "Revision", Integer.toString(record.revision()));
                    line(context, "Audit", "/cases audit " + id);
                });
            } else if (action.equals("audit")) {
                if (!begin(context)) return true;
                complete(context, repository.caseEvents(id), events -> {
                    title(context, "Cᴀsᴇ ᴀᴜᴅɪᴛ · ʟᴀᴛᴇsᴛ 20");
                    if (events.isEmpty()) line(context, "No events", "Check the full case ID.");
                    for (var event : events) line(context, event.sequence() + " · " + event.action() + " · " + event.actorName()
                            + " · " + java.time.Instant.ofEpochMilli(event.createdAt()), event.detail());
                });
            } else {
                String detail = action.equals("assign") && context.argument(2).isEmpty() ? actor(context).toString() : context.joinedFrom(2);
                if (detail.isBlank() || detail.length() > (action.equals("evidence") ? 2000 : 1000)
                        || detail.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException();
                if (action.equals("assign")) UUID.fromString(detail);
                if (!begin(context)) return true;
                complete(context, repository.updateCase(id, actor(context), context.sender().getName(), action.toUpperCase(Locale.ROOT), detail),
                        result -> { title(context, "Cᴀsᴇ ᴜᴘᴅᴀᴛᴇ sᴀᴠᴇᴅ"); line(context, result.id().toString(), "Revision " + result.revision() + "; previous details remain in the audit."); });
            }
        } catch (IllegalArgumentException invalid) { usage(context, "Use a full case UUID. assign accepts a staff UUID (or omit it to assign yourself); other edits require an audit note/reference."); }
        return true;
    }
    public List<String> suggestions(CommandContext context) {
        return context.arguments().length <= 1 ? List.of("gui", "list", "view", "audit", "assign", "note", "evidence", "appeal", "close", "reopen") : List.of();
    }
    private boolean enabled(CommandContext context) {
        if (configs.file(FILE).getBoolean("enabled", true)) return true;
        messages.sendRaw(context.sender(), "<orange>Cases are disabled.</orange> <gray>Review modules/moderation/cases.yml -> enabled.</gray>"); return false;
    }
    private boolean begin(CommandContext context) {
        if (pending.size() >= 128 || !pending.add(actor(context))) { messages.send(context.sender(), "antiabuse.slow-down"); return false; }
        messages.sendRaw(context.sender(), "<gray>Processing case request…</gray>"); return true;
    }
    private <T> void complete(CommandContext context, CompletableFuture<T> work, java.util.function.Consumer<T> success) {
        UUID actor = actor(context);
        work.whenComplete((value, failure) -> {
            pending.remove(actor);
            Runnable reply = () -> {
                String permission = context.label().equalsIgnoreCase("report") || context.label().endsWith(":report")
                        ? "essentialsdx.command.report" : "essentialsdx.command.cases";
                if (!context.sender().hasPermission(permission)) return;
                if (failure == null) success.accept(value);
                else {
                    Throwable cause = failure instanceof java.util.concurrent.CompletionException ? failure.getCause() : failure;
                    messages.sendRaw(context.sender(), "<red>Case request was not confirmed.</red><newline><gray><problem></gray>", Map.of("problem",
                            cause instanceof ModerationDeniedException ? cause.getMessage() : "Ask the owner to review case storage before retrying; details may already be saved."));
                    if (!(cause instanceof ModerationDeniedException)) org.bukkit.Bukkit.getLogger().log(java.util.logging.Level.SEVERE, "EssentialsDX case storage failure", cause);
                }
            };
            if (context.sender() instanceof Player player) scheduler.runEntity(player, () -> { if (player.isOnline()) reply.run(); }, () -> { });
            else scheduler.runGlobal(reply);
        });
    }
    private static UUID actor(CommandContext context) { return context.sender() instanceof Player p ? p.getUniqueId() : new UUID(0, 0); }
    private void title(CommandContext c, String title) { messages.sendRaw(c.sender(), "<orange><bold><title></bold></orange>", Map.of("title", title)); }
    private void line(CommandContext c, String label, String value) { messages.sendRaw(c.sender(), "<white><label></white><newline><gray>  <value></gray>", Map.of("label", label, "value", value)); }
    private void usage(CommandContext c, String text) { messages.sendRaw(c.sender(), "<orange><help></orange>", Map.of("help", text)); }
}
