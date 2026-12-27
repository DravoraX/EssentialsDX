package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.command.CommandRegistry;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.menu.HistoryMenuController;
import com.dravorax.essentialsdx.menu.MenuPresentation;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.DurationParser;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

final class RegionalHistoryCommands implements AutoCloseable {
    private static final UUID CONSOLE = new UUID(0, 4);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z").withZone(ZoneId.systemDefault());
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final RegionalStaffServices staff;
    private final RegionalPunishmentStore punishments;
    private final RegionalProfileStore profiles;
    private final PlayerWriteQueue writes;
    private final HistoryMenuController menu;
    private final Map<UUID, Object> pending = new ConcurrentHashMap<>();
    private volatile boolean closed;

    RegionalHistoryCommands(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                            RegionalStaffServices staff, RegionalPunishmentStore punishments, RegionalLedger ledger,
                            PlayerWriteQueue writes) {
        this.configs = configs;
        this.scheduler = scheduler;
        this.messages = messages;
        this.staff = staff;
        this.punishments = punishments;
        profiles = new RegionalProfileStore(ledger);
        this.writes = writes;
        menu = new HistoryMenuController(configs, messages, scheduler);
    }

    void install(Plugin plugin, CommandRegistry registry) {
        registry.register("history", "essentialsdx.command.history", Module.MODERATION, context -> command(context, false),
                context -> suggestions(context, false));
        registry.register("warnings", "essentialsdx.command.warnings", Module.MODERATION, context -> command(context, true),
                context -> suggestions(context, true));
        Bukkit.getPluginManager().registerEvents(menu, plugin);
    }

    private List<String> suggestions(CommandContext context, boolean warningsOnly) {
        var viewer = context.player().orElse(null);
        if (context.arguments().length == 2 && !warningsOnly
                && context.sender().hasPermission("essentialsdx.history.archived")) return List.of("all");
        if (context.arguments().length > 1) return List.of();
        return Bukkit.getOnlinePlayers().stream()
                .filter(player -> staff.authority(player.getUniqueId()) != null && (viewer == null || viewer.canSee(player)))
                .map(Player::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    boolean command(CommandContext context, boolean warningsOnly) {
        String name = context.argument(0);
        String command = warningsOnly ? "warnings" : "history";
        boolean includeArchived = !warningsOnly && context.arguments().length == 2 && context.lowerArgument(1).equals("all");
        if (!name.matches("[a-zA-Z0-9_]{1,16}") || context.arguments().length != 1 && !includeArchived) {
            messages.send(context.sender(), "error.invalid-arguments",
                    Map.of("usage", warningsOnly ? "/warnings <player>" : "/history <player> [all]"));
            return true;
        }
        if (!allowed(context.sender(), command, includeArchived)) {
            messages.send(context.sender(), "error.no-permission");
            return true;
        }
        Player viewer = context.sender() instanceof Player player ? player : null;
        Player local = Bukkit.getPlayerExact(name);
        if (local != null && !visible(viewer, local)) {
            messages.send(context.sender(), "error.player-not-found", Map.of("player", name));
            return true;
        }
        var requested = new Subject(local == null ? null : local.getUniqueId(), local == null ? name : local.getName());
        load(context.sender(), viewer, requested, warningsOnly, includeArchived, 0);
        return true;
    }

    private void load(CommandSender sender, Player viewer, Subject subject, boolean warningsOnly, boolean archived, int page) {
        String command = warningsOnly ? "warnings" : "history";
        if (!allowed(sender, command, archived)) return;
        long revision = configs.revision();
        UUID viewerId = viewer == null ? CONSOLE : viewer.getUniqueId();
        Object authority = viewer == null ? null : staff.authority(viewerId);
        if (viewer != null && authority == null) return;
        var priorMenu = viewer == null ? null : MenuPresentation.currentInventory(messages, viewer);
        int size = viewer == null ? 10 : menu.pageSize();
        Object request = new Object();
        if (pending.putIfAbsent(viewerId, request) != null) {
            messages.sendRaw(sender, "<muted>A history page is loading. Try again shortly.</muted>");
            return;
        }
        writes.submit(viewerId, () -> {
            Subject resolved = subject;
            if (resolved.id() == null) {
                var profile = profiles.find(null, subject.name(), null);
                if (profile.isEmpty()) return null;
                var found = profile.orElseThrow();
                resolved = new Subject(found.player(), found.name());
            }
            return new Result(resolved, punishments.page(resolved.id(), warningsOnly, archived, page, size));
        }).whenComplete((result, error) -> {
            Runnable display = () -> {
                if (!pending.remove(viewerId, request) || closed || configs.revision() != revision
                        || !allowed(sender, command, archived)
                        || viewer != null && (!authority.equals(staff.authority(viewerId))
                            || priorMenu != MenuPresentation.currentInventory(messages, viewer))) return;
                if (error != null) {
                    messages.send(sender, "general.feature-unavailable", Map.of("feature", "Punishment history"));
                    return;
                }
                Player local = result == null ? null : Bukkit.getPlayer(result.subject().id());
                if (result == null || local != null && !visible(viewer, local)) {
                    messages.send(sender, "error.player-not-found", Map.of("player", subject.name()));
                    return;
                }
                if (viewer == null) showConsole(sender, result);
                else {
                    var recordPage = result.page();
                    var entries = recordPage.entries().stream().map(entry -> new HistoryMenuController.Entry(
                            entry.punishment(), status(entry), entry.archive())).toList();
                    var history = new HistoryMenuController.Page(entries, recordPage.page(), recordPage.pages(), recordPage.total(), recordPage.active());
                    menu.showPage(viewer, result.subject().name(), local == viewer ? viewer : null, warningsOnly, archived, history,
                            next -> load(sender, viewer, result.subject(), warningsOnly, archived, next));
                }
            };
            Runnable dropped = () -> pending.remove(viewerId, request);
            if (viewer == null) scheduler.runGlobal(display, dropped);
            else scheduler.runEntity(viewer, display, dropped);
        });
    }

    private boolean visible(Player viewer, Player target) {
        return staff.authority(target.getUniqueId()) != null && (viewer == null || viewer.canSee(target));
    }

    private boolean allowed(CommandSender sender, String command, boolean archived) {
        var config = configs.file("modules/moderation/config.yml");
        return !closed && config.getBoolean("enabled", true) && config.getBoolean("commands." + command, true)
                && sender.hasPermission("essentialsdx.command." + command)
                && (!archived || sender.hasPermission("essentialsdx.history.archived"));
    }

    private void showConsole(CommandSender sender, Result result) {
        messages.sendUnprefixed(sender, "moderation.history-title", Map.of("player", result.subject().name()));
        if (result.page().entries().isEmpty()) {
            messages.send(sender, "moderation.history-empty");
            return;
        }
        for (var item : result.page().entries()) {
            var record = item.punishment();
            messages.sendUnprefixed(sender, "moderation.history-line", Map.of(
                    "status", status(item), "id", record.id().toString().substring(0, 8),
                    "type", record.type().name(), "staff", record.staffName(), "date", date(record.createdAtEpochMilli()),
                    "duration", DurationParser.describe(record.durationMillis()), "reason", record.reason()));
            if (!record.evidence().isBlank()) messages.send(sender, "moderation.history-evidence",
                    Map.of("evidence", record.evidence()));
            if (record.revokedAtEpochMilli() != 0) messages.sendRaw(sender,
                    "<muted>Revoked by <body><staff></body> · <date> · <reason></muted>",
                    Map.of("staff", record.revokedBy(), "date", date(record.revokedAtEpochMilli()), "reason", record.revocationReason()));
            if (item.archive() != null) messages.send(sender, "moderation.archive-detail", Map.of(
                    "staff", item.archive().actorName(), "date", date(item.archive().archivedAt()),
                    "reason", item.archive().reason(), "reference", item.archive().operationId()));
        }
    }

    private static String status(RegionalPunishmentStore.Entry entry) {
        var record = entry.punishment();
        var outcome = entry.outcome();
        if (outcome == RegionalPunishmentStore.Outcome.DISPATCHED && (record.type().muteLike() || record.type().banLike())) {
            if (record.revokedAtEpochMilli() != 0) return "REVOKED";
            return record.active() ? "ACTIVE" : "EXPIRED";
        }
        return outcome == RegionalPunishmentStore.Outcome.RECORDED ? "PENDING" : outcome.name();
    }

    private static String date(long epoch) {
        return DATE.format(Instant.ofEpochMilli(epoch));
    }

    void retire(UUID viewer) {
        pending.remove(viewer);
    }

    @Override public void close() {
        closed = true;
        pending.clear();
    }

    private record Subject(UUID id, String name) { }
    private record Result(Subject subject, RegionalPunishmentStore.Page page) { }
}

