package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.command.CommandRegistry;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.integration.LuckPermsRanks;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.moderation.PunishmentPolicy;
import com.dravorax.essentialsdx.moderation.PunishmentRecord;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Immediate punishments affect only the admitted local session. Their audits commit first. */
final class RegionalKickCommands {
    private static final String CONFIG = "modules/moderation/config.yml";
    private static final String COMMAND_PERMISSION = "essentialsdx.command.";
    private static final UUID CONSOLE = new UUID(0, 0);
    private static final String CHANGED = "The player session, staff access, or configuration changed. Review and retry.";

    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final RegionalPreferences ownership;
    private final RegionalPunishmentStore store;
    private final PlayerWriteQueue writes;
    private final RegionalStaffServices staff;

    RegionalKickCommands(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                         RegionalPreferences ownership, RegionalLedger ledger, PlayerWriteQueue writes,
                         RegionalStaffServices staff) {
        this(configs, scheduler, messages, ownership, new RegionalPunishmentStore(ledger), writes, staff);
    }

    RegionalKickCommands(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                         RegionalPreferences ownership, RegionalPunishmentStore store, PlayerWriteQueue writes,
                         RegionalStaffServices staff) {
        this.configs = configs;
        this.scheduler = scheduler;
        this.messages = messages;
        this.ownership = ownership;
        this.store = store;
        this.writes = writes;
        this.staff = staff;
    }

    void install(CommandRegistry commands) {
        commands.register("kick", COMMAND_PERMISSION + "kick", Module.MODERATION, this::kick, this::suggestions);
        commands.register("warn", COMMAND_PERMISSION + "warn", Module.MODERATION, this::warn, this::suggestions);
    }

    private List<String> suggestions(CommandContext context) {
        if (context.arguments().length > 1) return List.of();
        var viewer = context.sender() instanceof Player player ? player : null;
        return Bukkit.getOnlinePlayers().stream()
                .filter(target -> staff.authority(target.getUniqueId()) != null)
                .filter(target -> viewer == null || viewer.canSee(target))
                .map(Player::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    boolean kick(CommandContext context) {
        return apply(context, PunishmentType.KICK);
    }

    boolean warn(CommandContext context) {
        return apply(context, PunishmentType.WARN);
    }

    CompletableFuture<Integer> applyPreset(Player target, RegionalPunishmentCommands.Change change,
                                           BooleanSupplier current,
                                           Supplier<CompletionStage<BooleanSupplier>> reconfirm) {
        var review = change.preset();
        var type = change.type();
        if (target == null || review == null || change.revoking() || change.durationMillis() != 0
                || (type != PunishmentType.KICK && type != PunishmentType.WARN)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid immediate punishment preset"));
        }
        var subject = change.target();
        if (!subject.id().equals(target.getUniqueId()) || subject.authority() == null)
            return CompletableFuture.failedFuture(new ModerationDeniedException(CHANGED));
        var actor = change.actor();
        var record = new PunishmentRecord(change.operation(), subject.id(), subject.name(), actor.id(), actor.name(),
                type, change.reason(), 0, System.currentTimeMillis(), 0, "", change.evidence(),
                false, 0, "", review.offenceId(), "", "");
        return writes.submit(subject.id(), () -> {
            if (!current.getAsBoolean()) throw new ModerationDeniedException(CHANGED);
            store.record(record, subject.authority(), actor, review, current);
            return null;
        }).handle((ignored, failure) -> {
            if (failure != null) {
                Throwable cause = unwrap(failure);
                if (cause instanceof ModerationDeniedException || cause instanceof RejectedExecutionException)
                    throw new CompletionException(cause);
                throw unresolved(record.id());
            }
            return null;
        }).thenCompose(ignored -> deliverPreset(target, record, current, reconfirm))
                .thenCompose(outcome -> finishPreset(subject.authority(), record, outcome));
    }

    private CompletableFuture<RegionalPunishmentStore.Outcome> deliverPreset(Player target, PunishmentRecord record,
                                BooleanSupplier current, Supplier<CompletionStage<BooleanSupplier>> reconfirm) {
        try {
            if (current.getAsBoolean()) {
                return reconfirm.get().toCompletableFuture().copy().orTimeout(3, TimeUnit.SECONDS)
                        .handle((approved, failure) -> failure == null && approved != null
                                ? dispatchPreset(target, record, current, approved)
                                : CompletableFuture.completedFuture(RegionalPunishmentStore.Outcome.ABORTED))
                        .thenCompose(outcome -> outcome);
            }
        } catch (RuntimeException | LinkageError unavailable) {
            // Staff or target authority could not be rechecked after saving the audit.
        }
        return CompletableFuture.completedFuture(RegionalPunishmentStore.Outcome.ABORTED);
    }

    private CompletableFuture<RegionalPunishmentStore.Outcome> dispatchPreset(Player target, PunishmentRecord record,
                                                                              BooleanSupplier current, BooleanSupplier approved) {
        var result = new CompletableFuture<RegionalPunishmentStore.Outcome>();
        var claimed = new AtomicBoolean();
        Runnable abort = () -> {
            if (claimed.compareAndSet(false, true)) result.complete(RegionalPunishmentStore.Outcome.ABORTED);
        };
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        try {
            scheduler.runEntity(target, () -> {
                if (!claimed.compareAndSet(false, true)) return;
                final Map<String, String> details;
                try {
                    details = deliveryDetails(record);
                } catch (RuntimeException | LinkageError unavailable) {
                    result.complete(RegionalPunishmentStore.Outcome.ABORTED);
                    return;
                }
                if (!stillApproved(deadline, current, approved)) {
                    result.complete(RegionalPunishmentStore.Outcome.ABORTED);
                    return;
                }
                try {
                    deliver(target, record.type(), details);
                    result.complete(RegionalPunishmentStore.Outcome.DISPATCHED);
                } catch (RuntimeException | LinkageError unavailable) {
                    result.complete(RegionalPunishmentStore.Outcome.UNCERTAIN);
                }
            }, abort);
            if (!claimed.get()) CompletableFuture.delayedExecutor(2, TimeUnit.SECONDS).execute(abort);
        } catch (RuntimeException | LinkageError unavailable) {
            abort.run();
        }
        return result;
    }

    private static boolean stillApproved(long deadline, BooleanSupplier current, BooleanSupplier approved) {
        try {
            return System.nanoTime() - deadline < 0 && current.getAsBoolean() && approved.getAsBoolean();
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    private CompletableFuture<Integer> finishPreset(FencedPlayerWrite authority, PunishmentRecord record,
                                                     RegionalPunishmentStore.Outcome outcome) {
        return writes.submit(record.playerId(), () -> {
            store.finish(record.id(), authority, outcome);
            return null;
        }).handle((ignored, failure) -> {
            if (failure != null) throw unresolved(record.id());
            if (outcome == RegionalPunishmentStore.Outcome.UNCERTAIN) throw new PresetUnconfirmed(record.id());
            if (outcome == RegionalPunishmentStore.Outcome.ABORTED)
                throw new ModerationDeniedException(CHANGED + " Audit " + record.id());
            try {
                if (notifyStaff()) notifyStaff(record);
            } catch (RuntimeException | LinkageError unavailable) {
                // Staff notification is optional and cannot undo a confirmed delivery.
            }
            return 1;
        });
    }

    private static Throwable unwrap(Throwable failure) {
        while (failure instanceof CompletionException && failure.getCause() != null) failure = failure.getCause();
        return failure;
    }

    private static PresetUnconfirmed unresolved(UUID id) {
        auditWarning(id);
        return new PresetUnconfirmed(id);
    }

    static final class PresetUnconfirmed extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        private PresetUnconfirmed(UUID id) {
            super("The punishment outcome could not be confirmed. Review audit " + id + " before retrying.");
        }
    }

    private boolean apply(CommandContext context, PunishmentType type) {
        var sender = context.sender();
        String label = type.name().toLowerCase(Locale.ROOT);
        if (context.arguments().length == 0) {
            messages.send(sender, "error.invalid-arguments",
                    Map.of("usage", "/" + label + " <player> [reason] [--evidence notes]"));
            return true;
        }
        if (!sender.hasPermission(PunishmentPolicy.actionPermission(type))) {
            deny(sender, "Missing " + PunishmentPolicy.actionPermission(type));
            return true;
        }
        var actor = sender instanceof Player player ? player : null;
        UUID actorId = actor == null ? CONSOLE : actor.getUniqueId();
        Object actorStamp = actor == null ? null : staff.authority(actorId);
        if (actor != null && actorStamp == null) {
            deny(sender, CHANGED);
            return true;
        }
        var target = Bukkit.getPlayerExact(context.argument(0));
        UUID targetId = target == null ? null : target.getUniqueId();
        Object targetStamp = target == null ? null : staff.authority(targetId);
        var lease = targetStamp == null ? null : ownership.authority(targetId).orElse(null);
        if (lease == null || actor != null && !actor.canSee(target)) {
            messages.send(sender, "error.player-not-found", Map.of("player", context.argument(0)));
            return true;
        }
        var text = parse(context.arguments(), configs.file(CONFIG).getString("default-reason", "No reason provided"));
        if (text == null) {
            deny(sender, "Use at most 1,000 characters for the reason and 4,000 for evidence. Remove control characters.");
            return true;
        }
        var request = new Request(sender, actor, actorId, actorStamp, target, targetId, targetStamp, lease, text, type, label,
                configs.revision(), System.nanoTime() + TimeUnit.SECONDS.toNanos(10));
        if (Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
            try {
                LuckPermsRanks.load(targetId).orTimeout(5, TimeUnit.SECONDS).whenComplete((rank, failure) -> {
                    if (failure == null) prepare(request, rank);
                    else reply(request, () -> deny(sender, "LuckPerms rank could not be checked. Try again."));
                });
            } catch (RuntimeException | LinkageError failure) {
                deny(sender, "LuckPerms rank could not be checked. Try again.");
            }
        } else prepare(request, permission -> false);
        return true;
    }

    private void prepare(Request request, Predicate<String> networkRank) {
        scheduler.runEntity(request.target, () -> {
            if (!current(request)) {
                reply(request, () -> deny(request.sender, CHANGED));
                return;
            }
            final int targetPower;
            try {
                targetPower = subjectPower(request, networkRank);
            } catch (RuntimeException | LinkageError failure) {
                reply(request, () -> deny(request.sender, "Target rank could not be checked. Try again."));
                return;
            }
            String targetName = request.target.getName();
            reply(request, () -> record(request, targetName, targetPower, networkRank));
        }, () -> reply(request, () -> deny(request.sender, CHANGED)));
    }

    private void record(Request request, String targetName, int targetPower, Predicate<String> networkRank) {
        var authorization = authorize(request, targetPower);
        if (authorization.problem != null) {
            deny(request.sender, authorization.problem);
            return;
        }
        var record = new PunishmentRecord(UUID.randomUUID(), request.targetId, targetName, request.actorId,
                request.sender.getName(), request.type, request.text.reason, 0, System.currentTimeMillis(),
                0, "", request.text.evidence, false, 0, "");
        writes.submit(request.targetId, () -> {
            if (!current(request)) return false;
            store.record(record, request.lease);
            return true;
        }).whenComplete((saved, failure) -> {
            if (failure != null) {
                auditWarning(record.id());
                reply(request, () -> deny(request.sender, "The audit write was not confirmed. Reference " + record.id()));
            } else if (!saved) reply(request, () -> deny(request.sender, CHANGED));
            else runOnSender(request.sender, () -> dispatch(request, record, targetPower, networkRank),
                    () -> finish(request, record, RegionalPunishmentStore.Outcome.ABORTED, CHANGED));
        });
    }

    private void dispatch(Request request, PunishmentRecord record, int targetPower, Predicate<String> networkRank) {
        var authorization = authorize(request, targetPower);
        if (authorization.problem != null) {
            finish(request, record, RegionalPunishmentStore.Outcome.ABORTED, authorization.problem);
            return;
        }
        var details = deliveryDetails(record);
        long authorizationExpires = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        scheduler.runEntity(request.target, () -> {
            try {
                if (System.nanoTime() - authorizationExpires >= 0
                        || !current(request) || authorization.power <= subjectPower(request, networkRank)) {
                    finish(request, record, RegionalPunishmentStore.Outcome.ABORTED, CHANGED);
                    return;
                }
            } catch (RuntimeException | LinkageError failure) {
                finish(request, record, RegionalPunishmentStore.Outcome.ABORTED, "Target rank could not be checked.");
                return;
            }
            try {
                deliver(request.target, record.type(), details);
            } catch (RuntimeException | LinkageError failure) {
                finish(request, record, RegionalPunishmentStore.Outcome.UNCERTAIN,
                        "Delivery could not be confirmed.");
                return;
            }
            finish(request, record, RegionalPunishmentStore.Outcome.DISPATCHED, null);
        }, () -> finish(request, record, RegionalPunishmentStore.Outcome.ABORTED, CHANGED));
    }

    private Map<String, String> deliveryDetails(PunishmentRecord record) {
        var appealUrl = configs.file(PunishmentPolicy.FILE).getString("appeal-url", "");
        String appeal = record.id() + (appealUrl.isBlank() ? "" : " · " + appealUrl.replace("{id}", record.id().toString()));
        return Map.of("reason", record.reason(), "appeal", appeal);
    }

    private void deliver(Player target, PunishmentType type, Map<String, String> details) {
        if (type == PunishmentType.KICK) {
            target.kickPlayer(messages.legacy("<red>You were removed from the server.</red><newline>"
                    + "<gray><reason></gray><newline><gray>Appeal reference: <appeal></gray>", details));
        } else {
            messages.sendRaw(target, "<orange><bold>Wᴀʀɴɪɴɢ</bold></orange>"
                    + "<newline><gray><reason></gray><newline><gray>Appeal reference: <appeal></gray>", details);
        }
    }

    private void finish(Request request, PunishmentRecord record, RegionalPunishmentStore.Outcome outcome, String problem) {
        writes.submit(request.targetId, () -> {
            store.finish(record.id(), request.lease, outcome);
            return null;
        }).whenComplete((ignored, failure) -> {
            if (failure != null) auditWarning(record.id());
            if (failure == null && outcome == RegionalPunishmentStore.Outcome.DISPATCHED && notifyStaff()) {
                notifyStaff(record);
            }
            reply(request, () -> {
                if (outcome == RegionalPunishmentStore.Outcome.UNCERTAIN)
                    messages.sendRaw(request.sender, "<orange><problem></orange> <gray>Audit <reference></gray>",
                            Map.of("problem", problem, "reference", record.id()));
                else if (problem != null) deny(request.sender, problem + " Audit " + record.id());
                else messages.sendRaw(request.sender,
                        request.type == PunishmentType.KICK
                                ? "<lime>Requested a kick for <player>.</lime> <gray>Audit <reference></gray>"
                                : "<lime>Warned <player>.</lime> <gray>Audit <reference></gray>",
                        Map.of("player", record.playerName(), "reference", record.id()));
                if (failure != null) messages.sendRaw(request.sender, "<orange>The audit outcome could not be saved. Review <reference> before retrying.</orange>",
                        Map.of("reference", record.id()));
            });
        });
    }

    private void notifyStaff(PunishmentRecord record) {
        notifyStaff(record.staffName(), record.playerName(), record.type(), record.reason(), "immediate");
    }

    void notifyStaff(String staffName, String playerName, PunishmentType type, String reason, String duration) {
        try {
            if (!notifyStaff()) return;
            scheduler.runGlobal(() -> Bukkit.getOnlinePlayers().forEach(viewer -> {
                UUID id = viewer.getUniqueId();
                Object stamp = staff.authority(id);
                if (stamp == null) return;
                scheduler.runEntity(viewer, () -> {
                    if (stamp.equals(staff.authority(id)) && notifyStaff()
                            && viewer.hasPermission("essentialsdx.moderation.notify")) {
                        messages.send(viewer, "moderation.staff-notify", Map.of("staff", staffName,
                                "player", playerName, "type", type.name(), "reason", reason, "duration", duration));
                    }
                }, () -> { });
            }));
        } catch (RuntimeException | LinkageError unavailable) {
            // Notifications are optional after a durable action.
        }
    }

    private boolean notifyStaff() {
        var module = configs.file(CONFIG);
        return module.getBoolean("enabled", true) && module.getBoolean("notify-staff", true);
    }

    private Authorization authorize(Request request, int targetPower) {
        if (!current(request) || !request.sender.hasPermission(COMMAND_PERMISSION + request.label)
                || request.actor != null && !request.actor.canSee(request.target)) return new Authorization(0, CHANGED);
        var policy = new PunishmentPolicy(configs.file(PunishmentPolicy.FILE));
        var role = policy.role(request.sender::hasPermission, request.sender.isOp(), request.actor == null);
        return new Authorization(role.power(), policy.denial(request.sender::hasPermission, role, targetPower,
                request.actorId.equals(request.targetId), request.type, Duration.ZERO, request.text.evidence));
    }

    private int subjectPower(Request request, Predicate<String> networkRank) {
        return new PunishmentPolicy(configs.file(PunishmentPolicy.FILE))
                .role(node -> request.target.hasPermission(node) || networkRank.test(node), request.target.isOp(), false).power();
    }

    private boolean current(Request request) {
        var module = configs.file(CONFIG);
        return System.nanoTime() - request.deadline < 0 && configs.revision() == request.revision
                && module.getBoolean("enabled", true) && module.getBoolean("commands." + request.label, true)
                && actorCurrent(request) && request.targetStamp.equals(staff.authority(request.targetId))
                && ownership.authority(request.targetId).filter(request.lease::equals).isPresent();
    }

    private boolean actorCurrent(Request request) {
        return request.actor == null || request.actorStamp.equals(staff.authority(request.actorId));
    }

    private void reply(Request request, Runnable result) {
        runOnSender(request.sender, () -> {
            if (actorCurrent(request)) result.run();
        }, () -> { });
    }

    private void runOnSender(CommandSender sender, Runnable result, Runnable retired) {
        if (sender instanceof Player player) scheduler.runEntity(player, result, retired);
        else scheduler.runGlobal(result, retired);
    }

    private void deny(CommandSender sender, String problem) {
        messages.send(sender, "moderation.denied", Map.of("problem", problem));
    }

    private static void auditWarning(UUID id) {
        Bukkit.getLogger().warning("EssentialsDX regional punishment audit could not be confirmed for " + id);
    }

    static Text parse(String[] arguments, String fallback) {
        return parse(arguments, 1, fallback);
    }

    static Text parse(String[] arguments, int reasonStart, String fallback) {
        int separator = reasonStart;
        while (separator < arguments.length && !arguments[separator].equalsIgnoreCase("--evidence")
                && !arguments[separator].regionMatches(true, 0, "--evidence=", 0, 11)) separator++;
        String reason = String.join(" ", Arrays.copyOfRange(arguments, reasonStart, separator)).strip();
        String evidence = "";
        if (separator < arguments.length) {
            String attached = arguments[separator].length() > 10 ? arguments[separator].substring(11) : "";
            evidence = (attached + " " + String.join(" ", Arrays.copyOfRange(arguments, separator + 1, arguments.length))).strip();
        }
        if (reason.isEmpty()) reason = fallback;
        if (reason.length() > 1000 || evidence.length() > 4000
                || reason.chars().anyMatch(Character::isISOControl) || evidence.chars().anyMatch(Character::isISOControl)) return null;
        return new Text(reason, evidence);
    }

    private record Request(CommandSender sender, Player actor, UUID actorId, Object actorStamp,
                           Player target, UUID targetId, Object targetStamp, FencedPlayerWrite lease, Text text,
                           PunishmentType type, String label, long revision, long deadline) { }
    private record Authorization(int power, String problem) { }
    record Text(String reason, String evidence) { }
}
