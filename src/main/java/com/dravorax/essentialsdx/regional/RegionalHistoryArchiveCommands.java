package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.command.CommandRegistry;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.integration.LuckPermsRanks;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.moderation.PunishmentPolicy;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** One-use history reviews bind the exact record selection and both local sessions. */
final class RegionalHistoryArchiveCommands implements AutoCloseable {
    private static final String COMMAND = "essentialsdx.command.clearhistory";
    private static final String ACTION = "essentialsdx.punish.action.archive";
    private static final String CONFIG = "modules/moderation/config.yml";
    private static final String USAGE = "/clearhistory <player> <audit reason> | /clearhistory <player> confirm <token>";
    private static final String CHANGED = "The player session, staff access or configuration changed. Review and retry.";
    private static final UUID CONSOLE = new UUID(0, 0);
    private static final int MAX_REVIEWS = 128;
    private static final int MAX_RECORDS = 1000;
    private static final long REVIEW_WINDOW = TimeUnit.SECONDS.toNanos(60);
    private static final long REQUEST_WINDOW = TimeUnit.SECONDS.toNanos(10);
    private static final long AUTHORIZATION_WINDOW = TimeUnit.SECONDS.toNanos(1);

    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final RegionalPreferences ownership;
    private final RegionalPunishmentStore store;
    private final PlayerWriteQueue writes;
    private final RegionalStaffServices staff;
    private final LongSupplier clock;
    private final Map<UUID, Review> reviews = new HashMap<>();
    private volatile boolean closed;

    RegionalHistoryArchiveCommands(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                                   RegionalPreferences ownership, RegionalPunishmentStore store,
                                   PlayerWriteQueue writes, RegionalStaffServices staff) {
        this(configs, scheduler, messages, ownership, store, writes, staff, System::nanoTime);
    }

    RegionalHistoryArchiveCommands(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                                   RegionalPreferences ownership, RegionalPunishmentStore store,
                                   PlayerWriteQueue writes, RegionalStaffServices staff, LongSupplier clock) {
        this.configs = configs;
        this.scheduler = scheduler;
        this.messages = messages;
        this.ownership = ownership;
        this.store = store;
        this.writes = writes;
        this.staff = staff;
        this.clock = clock;
    }

    void install(CommandRegistry commands) {
        commands.register("clearhistory", COMMAND, Module.MODERATION, this::execute);
    }

    boolean execute(CommandContext context) {
        var sender = context.sender();
        boolean confirm = context.lowerArgument(1).equals("confirm");
        if (context.arguments().length < 2 || confirm && context.arguments().length != 3) {
            messages.send(sender, "error.invalid-arguments", Map.of("usage", USAGE));
            return true;
        }
        if (!enabled() || !permitted(sender)) {
            deny(sender, "History archiving requires the clearhistory command and archive action permissions.");
            return true;
        }
        String reason = confirm ? "" : context.joinedFrom(1).strip();
        if (!confirm && (reason.isEmpty() || reason.length() > 1000 || reason.chars().anyMatch(Character::isISOControl))) {
            deny(sender, "Supply an audit reason of 1–1000 characters without control characters.");
            return true;
        }

        Player actor = sender instanceof Player player ? player : null;
        UUID actorId = actor == null ? CONSOLE : actor.getUniqueId();
        Object actorStamp = actor == null ? null : staff.authority(actorId);
        if (actor != null && actorStamp == null) {
            deny(sender, CHANGED);
            return true;
        }
        Player target = Bukkit.getPlayerExact(context.argument(0));
        UUID targetId = target == null ? null : target.getUniqueId();
        Object targetStamp = target == null ? null : staff.authority(targetId);
        FencedPlayerWrite lease = targetStamp == null ? null : ownership.authority(targetId).orElse(null);
        if (lease == null || actor != null && !actor.canSee(target)) {
            messages.send(sender, "error.player-not-found", Map.of("player", context.argument(0)));
            return true;
        }
        if (actorId.equals(targetId)) {
            deny(sender, "You cannot archive your own punishment history.");
            return true;
        }

        var identity = new Identity(actorId, actorStamp, targetId, targetStamp, lease, configs.revision());
        var request = new Request(sender, actor, target, identity, clock.getAsLong() + REQUEST_WINDOW);
        if (confirm) {
            var review = consume(identity, context.argument(2));
            if (review == null) {
                deny(sender, "Confirmation is missing, expired or changed. Review /clearhistory again.");
                return true;
            }
            checkRank(request, rank -> archive(request, review, rank), problem -> deny(sender, problem));
        } else {
            var draft = new Review(UUID.randomUUID(), identity, reason, List.of(), request.deadline);
            if (!reserve(draft)) {
                deny(sender, "History reviews are busy. Try again in a moment.");
                return true;
            }
            checkRank(request, rank -> preview(request, draft, rank.name), problem -> rejectDraft(request, draft, problem));
        }
        return true;
    }

    private void checkRank(Request request, Consumer<Rank> approved, Consumer<String> rejected) {
        if (!Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
            sampleTarget(request, permission -> false, approved, rejected);
            return;
        }
        try {
            LuckPermsRanks.load(request.identity.targetId).orTimeout(5, TimeUnit.SECONDS).whenComplete((rank, error) -> {
                if (error == null) sampleTarget(request, rank, approved, rejected);
                else onActor(request, () -> rejected.accept("LuckPerms rank could not be checked. Try again."));
            });
        } catch (RuntimeException | LinkageError error) {
            rejected.accept("LuckPerms rank could not be checked. Try again.");
        }
    }

    private void sampleTarget(Request request, Predicate<String> networkRank, Consumer<Rank> approved, Consumer<String> rejected) {
        Runnable unavailable = () -> onActor(request, () -> rejected.accept(CHANGED));
        scheduler.runEntity(request.target, () -> {
            if (!current(request)) {
                unavailable.run();
                return;
            }
            Rank rank;
            try {
                var policy = new PunishmentPolicy(configs.file(PunishmentPolicy.FILE));
                var target = request.target;
                int power = policy.role(node -> target.hasPermission(node) || networkRank.test(node), target.isOp(), false).power();
                rank = new Rank(target.getName(), power, clock.getAsLong());
            } catch (RuntimeException | LinkageError error) {
                onActor(request, () -> rejected.accept("Target rank could not be checked. Try again."));
                return;
            }
            onActor(request, () -> {
                if (!current(request) || !rankFresh(rank) || !permitted(request.sender)
                        || request.actor != null && !request.actor.canSee(request.target)) {
                    rejected.accept(CHANGED);
                    return;
                }
                var policy = new PunishmentPolicy(configs.file(PunishmentPolicy.FILE));
                int power = policy.role(request.sender::hasPermission, request.sender.isOp(), request.actor == null).power();
                if (power <= rank.power) rejected.accept("Target rank is protected.");
                else approved.accept(rank);
            });
        }, unavailable);
    }

    private void preview(Request request, Review draft, String targetName) {
        writes.submit(draft.identity.targetId, () -> current(request) ? store.archiveCandidates(draft.identity.targetId) : null)
                .whenComplete((ids, error) -> onActor(request, () -> {
                    if (error != null) {
                        rejectDraft(request, draft, "History could not be read. Try again.");
                    } else if (ids == null || !current(request) || !permitted(request.sender)
                            || request.actor != null && !request.actor.canSee(request.target)) {
                        rejectDraft(request, draft, CHANGED);
                    } else if (ids.isEmpty()) {
                        rejectDraft(request, draft, "No closed records to archive. Active punishments remain visible.");
                    } else if (ids.size() > MAX_RECORDS) {
                        rejectDraft(request, draft, "More than 1,000 closed records need an owner storage review.");
                    } else if (complete(draft, ids)) {
                        messages.send(request.sender, "moderation.archive-review", Map.of("amount", ids.size(),
                                "reason", draft.reason, "player", targetName, "token", draft.token));
                    }
                }));
    }

    private void archive(Request request, Review review, Rank rank) {
        var identity = review.identity;
        String actorName = request.sender.getName();
        BooleanSupplier stillAuthorized = () ->
                current(request) && !expired(review.expires) && rankFresh(rank);
        writes.submit(identity.targetId, () -> stillAuthorized.getAsBoolean()
                ? store.archive(identity.targetId, identity.lease, review.ids, review.token, identity.actorId,
                        actorName, review.reason, stillAuthorized)
                : null).whenComplete((count, error) -> onActor(request, () -> {
                    Throwable failure = error instanceof CompletionException ? error.getCause() : error;
                    if (failure instanceof ModerationDeniedException) {
                        deny(request.sender, "The history, session or authorization changed. Review /clearhistory again.");
                    } else if (failure != null) {
                        Bukkit.getLogger().warning("EssentialsDX regional history archive was not confirmed for " + review.token);
                        deny(request.sender, "Archive not confirmed. Review the current history before retrying. Reference " + review.token);
                    } else if (count == null) {
                        deny(request.sender, CHANGED);
                    } else {
                        messages.send(request.sender, "moderation.archive-saved", Map.of("amount", count, "reference", review.token));
                    }
                }));
    }

    private synchronized boolean reserve(Review draft) {
        reviews.values().removeIf(review -> expired(review.expires));
        UUID actor = draft.identity.actorId;
        var existing = reviews.get(actor);
        if (closed || existing == null && reviews.size() >= MAX_REVIEWS || existing != null && existing.ids.isEmpty()) return false;
        reviews.put(actor, draft);
        return true;
    }

    private synchronized boolean complete(Review draft, List<UUID> ids) {
        return !closed && !expired(draft.expires) && reviews.replace(draft.identity.actorId, draft,
                new Review(draft.token, draft.identity, draft.reason, List.copyOf(ids), clock.getAsLong() + REVIEW_WINDOW));
    }

    private synchronized Review consume(Identity identity, String token) {
        var review = reviews.get(identity.actorId);
        if (review == null) return null;
        if (expired(review.expires)) {
            reviews.remove(identity.actorId);
            return null;
        }
        if (review.ids.isEmpty() || !review.identity.equals(identity) || !review.token.toString().equalsIgnoreCase(token)) return null;
        return reviews.remove(identity.actorId);
    }

    private void rejectDraft(Request request, Review draft, String problem) {
        synchronized (this) {
            reviews.remove(draft.identity.actorId, draft);
        }
        deny(request.sender, problem);
    }

    private boolean current(Request request) {
        var identity = request.identity;
        return enabled() && !expired(request.deadline) && configs.revision() == identity.revision
                && actorCurrent(identity) && identity.targetStamp.equals(staff.authority(identity.targetId))
                && ownership.authority(identity.targetId).filter(identity.lease::equals).isPresent();
    }

    private boolean enabled() {
        if (closed) return false;
        var module = configs.file(CONFIG);
        return module.getBoolean("enabled", true) && module.getBoolean("commands.clearhistory", true);
    }

    private boolean rankFresh(Rank rank) {
        return clock.getAsLong() - rank.sampledAt < AUTHORIZATION_WINDOW;
    }

    private boolean expired(long deadline) {
        return clock.getAsLong() - deadline >= 0;
    }

    private boolean actorCurrent(Identity identity) {
        return !closed && (identity.actorStamp == null || identity.actorStamp.equals(staff.authority(identity.actorId)));
    }

    private static boolean permitted(CommandSender sender) {
        return sender.hasPermission(COMMAND) && sender.hasPermission(ACTION);
    }

    private void onActor(Request request, Runnable action) {
        Runnable guarded = () -> {
            if (actorCurrent(request.identity)) action.run();
        };
        if (request.actor == null) scheduler.runGlobal(guarded);
        else scheduler.runEntity(request.actor, guarded, () -> { });
    }

    private void deny(CommandSender sender, String problem) {
        messages.send(sender, "moderation.denied", Map.of("problem", problem));
    }

    @Override
    public synchronized void close() {
        closed = true;
        reviews.clear();
    }

    private record Identity(UUID actorId, Object actorStamp, UUID targetId, Object targetStamp,
                            FencedPlayerWrite lease, long revision) { }
    private record Request(CommandSender sender, Player actor, Player target, Identity identity, long deadline) { }
    private record Review(UUID token, Identity identity, String reason, List<UUID> ids, long expires) { }
    private record Rank(String name, int power, long sampledAt) { }
}
