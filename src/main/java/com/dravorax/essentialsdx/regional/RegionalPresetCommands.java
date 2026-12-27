package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.command.CommandRegistry;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.integration.LuckPermsRanks;
import com.dravorax.essentialsdx.menu.PunishMenuController;
import com.dravorax.essentialsdx.menu.PunishMenuController.RegionalApplied;
import com.dravorax.essentialsdx.menu.PunishMenuController.RegionalRejection;
import com.dravorax.essentialsdx.menu.PunishMenuController.RegionalReview;
import com.dravorax.essentialsdx.menu.PunishMenuController.RegionalUnconfirmed;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.DurationParser;
import com.dravorax.essentialsdx.moderation.EscalationPolicy;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.moderation.PunishmentPolicy;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.regional.RegionalPunishmentCommands.Action;
import com.dravorax.essentialsdx.regional.RegionalPunishmentCommands.Actor;
import com.dravorax.essentialsdx.regional.RegionalPunishmentCommands.Change;
import com.dravorax.essentialsdx.regional.RegionalPunishmentCommands.Target;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

/** Connects the shared punishment menu to fenced Regional writes and owner-thread authorization. */
final class RegionalPresetCommands implements PunishMenuController.RegionalBackend {
    private static final String CONFIG = "modules/moderation/config.yml";
    private static final String MENU = "modules/moderation/punish-menu.yml";
    private static final String PERMISSION = "essentialsdx.command.punish";
    private static final String CHANGED = "Staff access, the player session or configuration changed. Review again.";
    private static final long REVIEW_WINDOW = TimeUnit.SECONDS.toNanos(60);
    private static final long REQUEST_WINDOW = TimeUnit.SECONDS.toNanos(10);
    private static final long WRITE_WINDOW = TimeUnit.SECONDS.toNanos(1);

    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final RegionalPreferences ownership;
    private final RegionalStaffServices staff;
    private final RegionalBanSessions bans;
    private final PlayerWriteQueue writes;
    private final RegionalPunishmentStore store;
    private final RegionalPunishmentCommands actions;
    private final RegionalKickCommands kicks;

    RegionalPresetCommands(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                           RegionalPreferences ownership, RegionalStaffServices staff, RegionalBanSessions bans,
                           PlayerWriteQueue writes, RegionalPunishmentStore store,
                           RegionalPunishmentCommands actions, RegionalKickCommands kicks) {
        this.configs = configs;
        this.scheduler = scheduler;
        this.messages = messages;
        this.ownership = ownership;
        this.staff = staff;
        this.bans = bans;
        this.writes = writes;
        this.store = store;
        this.actions = actions;
        this.kicks = kicks;
    }

    void install(CommandRegistry commands, PunishMenuController menu) {
        commands.register("punish", PERMISSION, Module.MODERATION, context -> open(context, menu), this::suggestions);
    }

    private boolean open(CommandContext context, PunishMenuController menu) {
        Player actor = context.player().orElse(null);
        if (actor == null) return true;
        int arguments = context.arguments().length;
        if (arguments == 0 || arguments == 2 || arguments > 2 && !context.argument(1).equalsIgnoreCase("--evidence")) {
            messages.send(actor, "error.invalid-arguments", Map.of("usage", "/punish <player> [--evidence case-link-or-notes]"));
            return true;
        }
        String evidence = context.joinedFrom(2).strip();
        if (!validText(evidence, 4000)) {
            messages.send(actor, "moderation.denied", Map.of("problem", "Use at most 4,000 characters for evidence and remove control characters."));
            return true;
        }
        Player target = Bukkit.getPlayerExact(context.argument(0));
        if (target == actor) {
            messages.send(actor, "moderation.denied", Map.of("problem", "You cannot punish yourself."));
        } else if (scope(actor, target) == null) {
            messages.send(actor, "moderation.denied", Map.of("problem", "Choose a visible online player on this worker."));
        } else {
            menu.open(actor, target, evidence);
        }
        return true;
    }

    private List<String> suggestions(CommandContext context) {
        if (context.arguments().length > 1 || !(context.sender() instanceof Player actor)
                || actorAuthority(actor) == null) return List.of();
        return Bukkit.getOnlinePlayers().stream().filter(target -> target != actor && actor.canSee(target))
                .filter(target -> staff.authority(target.getUniqueId()) != null)
                .map(Player::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    @Override
    public Object actorAuthority(Player actor) {
        return bans.allowsCommands(actor) ? staff.authority(actor.getUniqueId()) : null;
    }

    @Override
    public Object authority(Player actor, OfflinePlayer target) {
        return target instanceof Player player ? scope(actor, player) : null;
    }

    private Scope scope(Player actor, Player target) {
        if (target == null || actor.getUniqueId().equals(target.getUniqueId()) || !actor.canSee(target)) return null;
        var actorId = actor.getUniqueId();
        var targetId = target.getUniqueId();
        Object actorStamp = actorAuthority(actor);
        Object targetStamp = staff.authority(targetId);
        var actorLease = ownership.authority(actorId).orElse(null);
        var targetLease = ownership.authority(targetId).orElse(null);
        if (actorStamp == null || targetStamp == null || actorLease == null || targetLease == null) return null;
        return new Scope(actorId, actorStamp, actorLease, targetId, targetStamp, targetLease);
    }

    @Override
    public CompletionStage<Integer> count(Player actor, OfflinePlayer target) {
        var scope = requireScope(actor, target);
        return writes.submit(scope.targetId(), () -> (int) Math.min(Integer.MAX_VALUE,
                store.page(scope.targetId(), false, false, 1, 1).total()));
    }

    @Override
    public CompletionStage<RegionalReview> review(Player actor, OfflinePlayer target, String id, String evidence) {
        long revision = configs.revision();
        var scope = requireScope(actor, target);
        var preset = preset(actor, id);
        require(validText(evidence, 4000), "Evidence is too long or contains control characters.");
        var policyConfig = configs.file(PunishmentPolicy.FILE);
        long lookback = policyConfig.getBoolean("escalation.enabled", true)
                ? Duration.ofDays(policyConfig.getInt("escalation.lookback-days", 30)).toMillis() : 0;
        return reportDenial(writes.submit(scope.targetId(), () -> store.previewPreset(scope.targetId(), id, lookback))
                .thenCompose(reviewed -> onOwner(actor, () -> {
                    require(revision == configs.revision() && scope.equals(authority(actor, target)), CHANGED);
                    var selection = selection(policyConfig, id, preset, reviewed.previousOffences());
                    var capability = new Capability(actor, (Player) target, scope, revision, preset, policyConfig,
                            evidence, selection, reviewed, System.nanoTime() + REVIEW_WINDOW, new AtomicBoolean());
                    staffRole(capability);
                    return new RegionalReview(selection.type(), selection.duration(), selection.previousOffences(), capability);
                })));
    }

    @Override
    public CompletionStage<RegionalApplied> submit(Player actor, OfflinePlayer target, String id, String evidence, Object proof) {
        if (!(proof instanceof Capability capability) || capability.actor() != actor || capability.target() != target
                || !capability.reviewed().offenceId().equals(id) || !capability.evidence().equals(evidence)
                || System.nanoTime() - capability.expires() >= 0 || !capability.used().compareAndSet(false, true)) {
            return CompletableFuture.failedFuture(new RegionalRejection("The review expired or was used. Reopen /punish to review again."));
        }
        staffRole(capability);
        long deadline = System.nanoTime() + REQUEST_WINDOW;
        BooleanSupplier current = () -> System.nanoTime() - deadline < 0 && current(capability);
        return reportDenial(networkRank(capability.scope().targetId())
                .thenCompose(rank -> onOwner(actor, () -> approval(capability, current))
                        .thenCompose(approved -> onOwner(capability.target(), () -> apply(capability, current, approved, rank)))
                        .thenCompose(Function.identity()))
                .thenApply(count -> new RegionalApplied(capability.selection().type(), capability.selection().duration())));
    }

    private CompletableFuture<Integer> apply(Capability capability, BooleanSupplier current, Approval approval,
                                             Predicate<String> networkRank) {
        var scope = capability.scope();
        var target = capability.target();
        requireTarget(capability, approval, current, networkRank);
        var selection = capability.selection();
        var change = new Change(UUID.randomUUID(), approval.actor(),
                new Target(scope.targetId(), target.getName(), scope.targetLease()), action(selection.type()),
                selection.duration().toMillis(), capability.preset().reason(), capability.evidence(), capability.reviewed());
        if (selection.type() == PunishmentType.KICK || selection.type() == PunishmentType.WARN) {
            return kicks.applyPreset(target, change, current,
                    () -> onOwner(capability.actor(), () -> {
                        var fresh = approval(capability, current);
                        return () -> {
                            requireTarget(capability, fresh, current, networkRank);
                            return true;
                        };
                    }));
        }
        return actions.applyReviewed(target, change, () -> approval.current(current)).thenApply(count -> {
            kicks.notifyStaff(change.actor().name(), change.target().name(), change.type(), change.reason(),
                    DurationParser.describe(change.durationMillis()));
            return count;
        });
    }

    private void requireTarget(Capability capability, Approval approval, BooleanSupplier current, Predicate<String> networkRank) {
        var target = capability.target();
        require(approval.current(current) && target.isOnline() && bans.allowsCommands(target), CHANGED);
        var policy = new PunishmentPolicy(capability.policyConfig());
        int power = policy.role(node -> target.hasPermission(node) || networkRank.test(node), target.isOp(), false).power();
        require(power < approval.power(), "Target is equally or more highly ranked than you.");
        require(approval.current(current), CHANGED);
    }

    private Approval approval(Capability capability, BooleanSupplier current) {
        require(current.getAsBoolean(), CHANGED);
        var role = staffRole(capability);
        var scope = capability.scope();
        return new Approval(new Actor(scope.actorId(), capability.actor().getName(), scope.actorLease()),
                role.power(), System.nanoTime() + WRITE_WINDOW);
    }

    private PunishmentPolicy.Role staffRole(Capability capability) {
        var actor = capability.actor();
        require(current(capability) && capability.scope().equals(authority(actor, capability.target())), CHANGED);
        require(actor.hasPermission(PERMISSION), "Missing " + PERMISSION);
        allow(actor, capability.preset().categoryPermission());
        allow(actor, capability.preset().presetPermission());
        allow(actor, PunishmentPolicy.actionPermission(capability.preset().type()));
        var selection = capability.selection();
        var policy = new PunishmentPolicy(capability.policyConfig());
        var role = policy.role(actor::hasPermission, actor.isOp(), false);
        var denied = policy.denial(actor::hasPermission, role, 0, false, selection.type(), selection.duration(), capability.evidence());
        require(denied == null, denied);
        return role;
    }

    /** Only session fences and the config revision may be read by the SQL executor. */
    private boolean current(Capability capability) {
        var scope = capability.scope();
        return capability.revision() == configs.revision()
                && scope.actorStamp().equals(staff.authority(scope.actorId()))
                && scope.targetStamp().equals(staff.authority(scope.targetId()))
                && scope.actorLease().equals(ownership.authority(scope.actorId()).orElse(null))
                && scope.targetLease().equals(ownership.authority(scope.targetId()).orElse(null));
    }

    private Scope requireScope(Player actor, OfflinePlayer target) {
        require(actor.hasPermission(PERMISSION), "Missing " + PERMISSION);
        var scope = (Scope) authority(actor, target);
        require(scope != null, CHANGED);
        return scope;
    }

    private Preset preset(Player actor, String id) {
        var config = configs.file(CONFIG);
        require(config.getBoolean("enabled", true) && config.getBoolean("commands.punish", true), "The punishment menu is disabled.");
        require(id != null && !id.isBlank() && id.indexOf('.') < 0 && validText(id, 128), "Invalid punishment preset.");
        var definition = config.getConfigurationSection("punishments." + id);
        require(definition != null && definition.getBoolean("enabled", true), "This punishment preset is disabled.");
        String category = definition.getString("category", "");
        var menu = configs.file(MENU).getConfigurationSection("categories");
        require(menu != null && !category.isBlank() && category.indexOf('.') < 0, "This punishment category is disabled.");
        var categoryConfig = menu.getConfigurationSection(category);
        if (categoryConfig == null) {
            var matches = menu.getKeys(false).stream().filter(category::equalsIgnoreCase).toList();
            if (matches.size() == 1) categoryConfig = menu.getConfigurationSection(matches.getFirst());
        }
        require(categoryConfig != null && categoryConfig.getBoolean("enabled", true), "This punishment category is disabled.");
        String categoryPermission = categoryConfig.getString("permission", "");
        String presetPermission = definition.getString("permission", "");
        allow(actor, categoryPermission);
        allow(actor, presetPermission);
        String reason = definition.getString("reason", id).strip();
        require(!reason.isEmpty() && validText(reason, 1_000), "This preset needs a reason of at most 1,000 characters without control characters.");
        try {
            var type = PunishmentType.valueOf(definition.getString("type", "WARN").toUpperCase(Locale.ROOT));
            var duration = DurationParser.parse(definition.getString("duration", "permanent")).orElseThrow();
            allow(actor, PunishmentPolicy.actionPermission(type));
            return new Preset(type, duration, reason, categoryPermission, presetPermission);
        } catch (IllegalArgumentException | java.util.NoSuchElementException invalid) {
            throw new RegionalRejection("This punishment preset has an invalid type or duration.");
        }
    }

    private static EscalationPolicy.Selection selection(YamlConfiguration policy, String id, Preset preset, long count) {
        final EscalationPolicy.Selection selection;
        try {
            selection = EscalationPolicy.select(policy, id, preset.type(), preset.duration(), count);
        } catch (IllegalArgumentException | java.util.NoSuchElementException invalid) {
            throw new RegionalRejection("This punishment preset has an invalid escalation stage.");
        }
        boolean zero = selection.duration().isZero();
        boolean valid = switch (selection.type()) {
            case KICK, WARN, BAN, MUTE, BLACKLIST -> zero;
            case TEMP_BAN, TEMP_MUTE -> !zero;
            case FREEZE, JAIL -> true;
        };
        require(valid, "Use a duration that matches this punishment type in the preset or escalation stage.");
        return selection;
    }

    private static Action action(PunishmentType type) {
        return switch (type) {
            case WARN -> Action.WARN;
            case KICK -> Action.KICK;
            case MUTE -> Action.MUTE;
            case TEMP_MUTE -> Action.TEMPORARY;
            case BAN -> Action.BAN;
            case TEMP_BAN -> Action.TEMP_BAN;
            case BLACKLIST -> Action.BLACKLIST;
            case FREEZE -> Action.FREEZE;
            case JAIL -> Action.JAIL;
        };
    }

    private static CompletableFuture<Predicate<String>> networkRank(UUID target) {
        try {
            if (!Bukkit.getPluginManager().isPluginEnabled("LuckPerms"))
                return CompletableFuture.completedFuture(node -> false);
            return LuckPermsRanks.load(target).orTimeout(5, TimeUnit.SECONDS).exceptionally(failure -> {
                throw new RegionalRejection("LuckPerms rank could not be checked. Try again.");
            });
        } catch (RuntimeException | LinkageError failure) {
            return CompletableFuture.failedFuture(new RegionalRejection("LuckPerms rank could not be checked. Try again."));
        }
    }

    private <T> CompletableFuture<T> onOwner(Player player, Supplier<T> action) {
        var result = new CompletableFuture<T>();
        Runnable retired = () -> result.completeExceptionally(new RegionalRejection(CHANGED));
        // The queued callback can run after this wait expires. Claim it before any side effect.
        var claimed = new AtomicBoolean();
        scheduler.runEntity(player, () -> {
            if (!claimed.compareAndSet(false, true)) return;
            try {
                result.complete(action.get());
            } catch (RuntimeException | LinkageError failure) {
                result.completeExceptionally(failure);
            }
        }, retired);
        if (!claimed.get()) {
            CompletableFuture.delayedExecutor(3, TimeUnit.SECONDS).execute(() -> {
                if (claimed.compareAndSet(false, true)) retired.run();
            });
        }
        return result;
    }

    private static <T> CompletableFuture<T> reportDenial(CompletableFuture<T> request) {
        return request.exceptionally(failure -> {
            Throwable cause = failure;
            while (cause instanceof CompletionException wrapped && wrapped.getCause() != null) cause = wrapped.getCause();
            if (cause instanceof ModerationDeniedException denied) throw new RegionalRejection(denied.getMessage());
            if (cause instanceof RegionalKickCommands.PresetUnconfirmed unconfirmed)
                throw new RegionalUnconfirmed(unconfirmed.getMessage());
            throw new CompletionException(cause);
        });
    }

    private static void allow(Player actor, String permission) {
        require(permission.isBlank() || actor.hasPermission(permission), "Missing " + permission);
    }

    private static boolean validText(String text, int maximum) {
        return text != null && text.length() <= maximum && text.codePoints().noneMatch(Character::isISOControl);
    }

    private static void require(boolean valid, String problem) {
        if (!valid) throw new RegionalRejection(problem);
    }

    private record Scope(UUID actorId, Object actorStamp, FencedPlayerWrite actorLease,
                         UUID targetId, Object targetStamp, FencedPlayerWrite targetLease) { }
    private record Preset(PunishmentType type, Duration duration, String reason, String categoryPermission,
                          String presetPermission) { }
    private record Capability(Player actor, Player target, Scope scope, long revision, Preset preset,
                              YamlConfiguration policyConfig, String evidence, EscalationPolicy.Selection selection,
                              RegionalPunishmentStore.PresetReview reviewed, long expires, AtomicBoolean used) { }
    private record Approval(Actor actor, int power, long deadline) {
        boolean current(BooleanSupplier request) {
            return System.nanoTime() - deadline < 0 && request.getAsBoolean();
        }
    }
}
