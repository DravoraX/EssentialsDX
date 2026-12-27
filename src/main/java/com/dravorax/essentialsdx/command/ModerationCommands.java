package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.menu.PunishMenuController;
import com.dravorax.essentialsdx.menu.HistoryMenuController;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.DurationParser;
import com.dravorax.essentialsdx.moderation.PunishmentRecord;
import com.dravorax.essentialsdx.moderation.PunishmentService;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

public final class ModerationCommands {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z")
            .withZone(ZoneId.systemDefault());
    private final PunishmentService punishments;
    private final PunishMenuController menu;
    private final HistoryMenuController historyMenu;
    private final MessageService messages;
    private final OfflinePlayerLookup playerLookup;

    public ModerationCommands(final PunishmentService punishments, final PunishMenuController menu,
                              final HistoryMenuController historyMenu, final MessageService messages,
                              final com.dravorax.essentialsdx.platform.PlatformScheduler scheduler,
                              final com.dravorax.essentialsdx.config.ConfigurationManager configurations) {
        this.punishments = punishments;
        this.menu = menu;
        this.historyMenu = historyMenu;
        this.messages = messages;
        this.playerLookup = new OfflinePlayerLookup(scheduler, configurations, messages);
    }

    public boolean punish(final CommandContext context) {
        final Optional<Player> staff = context.player();
        if (staff.isEmpty()) {
            return true;
        }
        if (context.arguments().length < 1 || context.arguments().length > 1
                && !context.argument(1).equalsIgnoreCase("--evidence")) {
            usage(context, "/punish <player> [--evidence case-link-or-notes]");
            return true;
        }
        target(context, true, "punish", "punish", target -> {
            menu.open(staff.get(), target, context.arguments().length > 1 ? context.joinedFrom(2) : "");
        });
        return true;
    }

    public boolean kick(final CommandContext context) {
        if (context.arguments().length < 1) {
            usage(context, "/kick <player> [reason] [--evidence notes]");
            return true;
        }
        final Player target = Bukkit.getPlayerExact(context.argument(0));
        if (target == null) {
            messages.send(context.sender(), "error.player-not-found", Map.of("player", context.argument(0)));
            return true;
        }
        apply(context, target, PunishmentType.KICK, Duration.ZERO, 1);
        return true;
    }

    public boolean ban(final CommandContext context) {
        return permanent(context, PunishmentType.BAN, "/ban <player> [reason] [--evidence notes]");
    }

    public boolean tempBan(final CommandContext context) {
        return temporary(context, PunishmentType.TEMP_BAN,
                "/tempban <player> <duration> [reason] [--evidence notes]");
    }

    public boolean unban(final CommandContext context) {
        return revoke(context, PunishmentService.bans(), "/unban <player>");
    }

    public boolean mute(final CommandContext context) {
        return permanent(context, PunishmentType.MUTE, "/mute <player> [reason] [--evidence notes]");
    }

    public boolean tempMute(final CommandContext context) {
        return temporary(context, PunishmentType.TEMP_MUTE,
                "/tempmute <player> <duration> [reason] [--evidence notes]");
    }

    public boolean unmute(final CommandContext context) {
        return revoke(context, PunishmentService.mutes(), "/unmute <player>");
    }

    public boolean warn(final CommandContext context) {
        return permanent(context, PunishmentType.WARN, "/warn <player> <reason> [--evidence notes]");
    }

    public boolean freeze(final CommandContext context) {
        return permanent(context, PunishmentType.FREEZE, "/freeze <player> [reason]");
    }

    public boolean unfreeze(final CommandContext context) {
        return revoke(context, EnumSet.of(PunishmentType.FREEZE), "/unfreeze <player>");
    }

    public boolean jail(final CommandContext context) {
        return permanent(context, PunishmentType.JAIL, "/jail <player> [reason]");
    }

    public boolean unjail(final CommandContext context) {
        return revoke(context, EnumSet.of(PunishmentType.JAIL), "/unjail <player>");
    }

    public boolean warnings(final CommandContext context) {
        if (context.arguments().length != 1) {
            usage(context, "/warnings <player>");
            return true;
        }
        target(context, true, "warnings", "warnings", target -> {
            showHistory(context, target, true);
        });
        return true;
    }

    public boolean history(final CommandContext context) {
        if (context.arguments().length < 1 || context.arguments().length > 2
                || context.arguments().length == 2 && !context.argument(1).equalsIgnoreCase("all")) {
            usage(context, "/history <player> [all]");
            return true;
        }
        target(context, true, "history", "history", target -> {
            showHistory(context, target, false);
        });
        return true;
    }

    public boolean clearHistory(final CommandContext context) {
        if (context.arguments().length < 2 || context.argument(1).equalsIgnoreCase("confirm") && context.arguments().length != 3) {
            usage(context, "/clearhistory <player> <audit reason> | /clearhistory <player> confirm <token>");
            return true;
        }
        target(context, true, "clearhistory", "clearhistory", target -> punishments.clearHistory(context.sender(), target,
                context.joinedFrom(1), context.argument(1).equalsIgnoreCase("confirm") ? context.argument(2) : null));
        return true;
    }

    private boolean permanent(final CommandContext context, final PunishmentType type, final String usage) {
        if (context.arguments().length < 1) {
            usage(context, usage);
            return true;
        }
        final String command = type.name().toLowerCase(Locale.ROOT);
        target(context, true, command, command, target -> {
            apply(context, target, type, Duration.ZERO, 1);
        });
        return true;
    }

    private boolean temporary(final CommandContext context, final PunishmentType type, final String usage) {
        if (context.arguments().length < 2) {
            usage(context, usage);
            return true;
        }
        final Optional<Duration> duration = DurationParser.parse(context.argument(1));
        if (duration.isEmpty() || duration.get().isZero()) {
            messages.send(context.sender(), "moderation.invalid-duration");
            return true;
        }
        final String command = type == PunishmentType.TEMP_BAN ? "tempban" : "tempmute";
        target(context, true, command, command, target -> {
            apply(context, target, type, duration.get(), 2);
        });
        return true;
    }

    private void apply(final CommandContext context, final OfflinePlayer target, final PunishmentType type,
                       final Duration duration, final int reasonIndex) {
        final ReasonEvidence parsed = reasonEvidence(context, reasonIndex);
        final String command = switch (type) {
            case TEMP_BAN -> "tempban";
            case TEMP_MUTE -> "tempmute";
            default -> type.name().toLowerCase(Locale.ROOT);
        };
        punishments.submit(context.sender(), target, type, duration, parsed.reason, parsed.evidence,
                "essentialsdx.command." + command, record ->
                messages.send(context.sender(), "moderation.applied", Map.of(
                "player", record.playerName(), "type", readable(type.name()),
                "duration", DurationParser.describe(record.durationMillis()))));
    }

    private boolean revoke(final CommandContext context, final Set<PunishmentType> types, final String usage) {
        if (context.arguments().length < 1) {
            usage(context, usage + " <audit reason>");
            return true;
        }
        final String label = usage.substring(1, usage.indexOf(' '));
        final String command = switch (label) { case "unfreeze" -> "freeze"; case "unjail" -> "jail"; default -> label; };
        target(context, false, label, command, target -> {
        punishments.revoke(context.sender(), target, types, context.joinedFrom(1),
                "essentialsdx.command." + command, changed ->
                messages.send(context.sender(), changed == 0 ? "moderation.none-active" : "moderation.revoked",
                Map.of("player", name(target), "amount", changed)));
        });
        return true;
    }

    private void showHistory(final CommandContext context, final OfflinePlayer target, final boolean warningsOnly) {
        boolean includeArchived = !warningsOnly && context.arguments().length == 2;
        if (includeArchived && !context.sender().hasPermission("essentialsdx.history.archived")) {
            messages.send(context.sender(), "error.no-permission");
            return;
        }
        if (context.sender() instanceof Player player) {
            historyMenu.open(player, target, warningsOnly, includeArchived);
            return;
        }
        final List<PunishmentRecord> records = (includeArchived ? punishments.history(target.getUniqueId())
                : punishments.visibleHistory(target.getUniqueId())).stream()
                .filter(record -> !warningsOnly || record.type() == PunishmentType.WARN)
                .limit(10)
                .toList();
        messages.sendUnprefixed(context.sender(), "moderation.history-title", Map.of("player", name(target)));
        if (records.isEmpty()) {
            messages.send(context.sender(), "moderation.history-empty");
            return;
        }
        for (final PunishmentRecord record : records) {
            if (includeArchived) punishments.archiveInfo(record.id()).ifPresent(archive ->
                    messages.send(context.sender(), "moderation.archive-detail", Map.of("staff", archive.actorName(),
                            "date", DATE.format(Instant.ofEpochMilli(archive.archivedAt())), "reason", archive.reason(), "reference", archive.operationId())));
            messages.sendUnprefixed(context.sender(), "moderation.history-line", Map.of(
                    "id", record.id().toString().substring(0, 8),
                    "type", readable(record.type().name()), "staff", record.staffName(),
                    "reason", record.reason(), "date", DATE.format(Instant.ofEpochMilli(record.createdAtEpochMilli())),
                    "duration", DurationParser.describe(record.durationMillis()),
                    "status", record.effectiveAt(System.currentTimeMillis()) ? "ACTIVE" : "INACTIVE"));
            if (!record.evidence().isBlank()) {
                messages.sendUnprefixed(context.sender(), "moderation.history-evidence",
                        Map.of("evidence", record.evidence()));
            }
        }
    }

    private ReasonEvidence reasonEvidence(final CommandContext context, final int from) {
        final List<String> reason = new java.util.ArrayList<>();
        final List<String> evidence = new java.util.ArrayList<>();
        boolean evidenceMode = false;
        for (int index = from; index < context.arguments().length; index++) {
            if (context.argument(index).equalsIgnoreCase("--evidence")) {
                evidenceMode = true;
            } else if (evidenceMode) {
                evidence.add(context.argument(index));
            } else {
                reason.add(context.argument(index));
            }
        }
        return new ReasonEvidence(String.join(" ", reason), String.join(" ", evidence));
    }

    private void target(final CommandContext context, final boolean requireKnown, final String command,
                        final String permission, final java.util.function.Consumer<OfflinePlayer> action) {
        playerLookup.resolve(context, context.argument(0), "moderation", command,
                "essentialsdx.command." + permission, requireKnown, action);
    }

    private static String name(final OfflinePlayer player) {
        return player.getName() == null ? player.getUniqueId().toString() : player.getName();
    }

    private static String readable(final String value) {
        final String normalized = value.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(normalized.charAt(0)) + normalized.substring(1);
    }

    private void usage(final CommandContext context, final String usage) {
        messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", usage));
    }

    private record ReasonEvidence(String reason, String evidence) { }
}
