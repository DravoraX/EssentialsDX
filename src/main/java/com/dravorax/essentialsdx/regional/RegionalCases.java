package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.menu.CaseMenuController;
import com.dravorax.essentialsdx.menu.CaseMenuController.NamedCase;
import com.dravorax.essentialsdx.menu.CaseMenuController.RegionalActor;
import com.dravorax.essentialsdx.moderation.CasePage;
import com.dravorax.essentialsdx.moderation.CaseRecord;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** Shared case I/O uses the same bounded FIFO as the actor's worker handoff. */
final class RegionalCases implements RegionalCaseCommands.Backend, CaseMenuController.RegionalBackend {
    private static final UUID CONSOLE = new UUID(0, 0);
    private final RegionalCaseStore store;
    private final RegionalProfileStore profiles;
    private final RegionalPreferences ownership;
    private final PlayerWriteQueue writes;
    private final UserStateService users;
    private final PlatformScheduler scheduler;
    private final RegionalTravel travel;
    private final Consumer<Player> activate;

    RegionalCases(RegionalLedger ledger, RegionalPreferences ownership, PlayerWriteQueue writes, UserStateService users,
                  PlatformScheduler scheduler, RegionalTravel travel, Consumer<Player> activate) {
        store = new RegionalCaseStore(ledger);
        profiles = new RegionalProfileStore(ledger);
        this.ownership = ownership;
        this.writes = writes;
        this.users = users;
        this.scheduler = scheduler;
        this.travel = travel;
        this.activate = activate;
    }

    @Override public void activate(Player player) { activate.accept(player); }

    @Override public Object session(UUID player) {
        return users.captureConversation(player, player).map(UserStateService.Conversation::senderSession).orElse(null);
    }

    @Override public Object activeSession(UUID player) { return session(player); }
    @Override public boolean owns(UUID player) { return ownership.authority(player).isPresent(); }

    @Override public CompletableFuture<UUID> resolveTarget(CommandContext context, String name) {
        Player viewer = context.sender() instanceof Player player ? player : null;
        Player local = Bukkit.getPlayerExact(name);
        if (local != null) {
            if (viewer != null && !visible(viewer, local)) return CompletableFuture.completedFuture(null);
            UUID id = local.getUniqueId();
            if (owns(id)) return CompletableFuture.completedFuture(id);
        }
        UUID actor = viewer == null ? CONSOLE : viewer.getUniqueId();
        return writes.submit(actor, () -> profiles.find(null, name, null).map(RegionalProfileStore.Profile::player).orElse(null));
    }

    @Override
    public CompletableFuture<CaseRecord> report(RegionalCaseCommands.Admission actor, CaseRecord report, int maximum,
                                               long windowMillis, BooleanSupplier current) {
        return submit(actor.actorId(), current, lease -> store.report(report, maximum, windowMillis, lease, current));
    }

    @Override
    public CompletableFuture<Optional<CaseRecord>> get(RegionalCaseCommands.Admission actor, UUID id, BooleanSupplier current) {
        return submit(actor.actorId(), current, lease -> store.caseById(id));
    }

    @Override
    public CompletableFuture<CasePage<CaseRecord>> page(RegionalCaseCommands.Admission actor, String status,
                                                       int page, int size, BooleanSupplier current) {
        return submit(actor.actorId(), current, lease -> store.casePage(status, page, size));
    }

    @Override
    public CompletableFuture<CasePage<CaseRecord.Event>> eventPage(RegionalCaseCommands.Admission actor, UUID id,
                                                                  int page, int size, BooleanSupplier current) {
        return submit(actor.actorId(), current, lease -> store.caseEventPage(id, page, size));
    }

    @Override
    public CompletableFuture<CaseRecord> edit(RegionalCaseCommands.Admission actor, UUID id, int expectedRevision,
                                             String action, String detail, BooleanSupplier current) {
        return submit(actor.actorId(), current, lease -> store.updateCase(id, actor.actorId(), actor.actorName(),
                action, detail, expectedRevision, lease, current));
    }

    @Override public CompletableFuture<CasePage<NamedCase>> page(RegionalActor actor, String status, int page, int size) {
        return submit(actor.id(), actor.current(), lease -> {
            var found = store.casePage(status, page, size);
            var names = profiles.names(found.entries().stream().map(CaseRecord::targetId).distinct().toList());
            return new CasePage<>(found.entries().stream().map(record -> new NamedCase(record, names.get(record.targetId()))).toList(),
                    found.total(), found.page(), found.pageSize());
        });
    }

    @Override public CompletableFuture<Optional<NamedCase>> find(RegionalActor actor, UUID id) {
        return submit(actor.id(), actor.current(), lease -> store.caseById(id).map(record -> {
            var name = profiles.find(record.targetId(), null, null).map(RegionalProfileStore.Profile::name).orElse(null);
            return new NamedCase(record, name);
        }));
    }

    @Override public CompletableFuture<CasePage<CaseRecord.Event>> events(RegionalActor actor, UUID id, int page, int size) {
        return submit(actor.id(), actor.current(), lease -> store.caseEventPage(id, page, size));
    }

    @Override public CompletableFuture<CaseRecord> update(RegionalActor actor, UUID id, String action, String detail, int expectedRevision) {
        return submit(actor.id(), actor.current(), lease -> store.updateCase(id, actor.id(), actor.name(),
                action, detail, expectedRevision, lease, actor.current()));
    }

    private <T> CompletableFuture<T> submit(UUID actor, BooleanSupplier current, Function<FencedPlayerWrite, T> work) {
        if (!current.getAsBoolean()) return CompletableFuture.failedFuture(inactive());
        if (actor.equals(CONSOLE)) return writes.submit(actor, () -> {
            if (!current.getAsBoolean()) throw inactive();
            return work.apply(null);
        });
        var lease = ownership.authority(actor).orElse(null);
        if (lease == null) return CompletableFuture.failedFuture(inactive());
        return writes.submit(actor, () -> {
            if (!current.getAsBoolean() || ownership.authority(actor).filter(lease::equals).isEmpty()) throw inactive();
            // The store calls the generation check while it holds database locks.
            // The SDK snapshot is checked here, outside the transaction.
            return work.apply(lease);
        });
    }

    private static ModerationDeniedException inactive() {
        return new ModerationDeniedException("Your worker session changed. Open the case again.");
    }

    @Override
    public CompletableFuture<Boolean> visit(Player viewer, CaseRecord record, BooleanSupplier guard) {
        UUID subject = record.targetId();
        Player target = Bukkit.getPlayer(subject);
        if (!guard.getAsBoolean() || !visible(viewer, target) || viewer.getUniqueId().equals(subject))
            return CompletableFuture.completedFuture(false);
        Object generation = session(subject);
        var lease = ownership.authority(subject).orElse(null);
        if (generation == null || lease == null) return CompletableFuture.completedFuture(false);

        var result = new CompletableFuture<Boolean>();
        BooleanSupplier targetCurrent = () -> generation == session(subject)
                && ownership.authority(subject).filter(lease::equals).isPresent();
        scheduler.runEntity(target, () -> {
            var point = targetCurrent.getAsBoolean() && target.isOnline() ? travel.caseVisitPoint(target) : null;
            if (point == null) { result.complete(false); return; }
            scheduler.runEntity(viewer, () -> {
                BooleanSupplier stillAllowed = () -> guard.getAsBoolean() && targetCurrent.getAsBoolean() && visible(viewer, target);
                if (!stillAllowed.getAsBoolean()) { result.complete(false); return; }
                travel.caseVisit(viewer, point, stillAllowed, () -> {
                    var reviewed = new CompletableFuture<Boolean>();
                    scheduler.runEntity(target, () -> {
                        try {
                            var current = targetCurrent.getAsBoolean() && target.isOnline() ? travel.caseVisitPoint(target) : null;
                            reviewed.complete(current != null && point.worldId().equals(current.worldId())
                                    && point.x() == current.x() && point.y() == current.y() && point.z() == current.z());
                        } catch (RuntimeException unavailable) { reviewed.complete(false); }
                    }, () -> reviewed.complete(false));
                    return reviewed;
                }).whenComplete((success, failure) -> {
                    if (failure != null) result.completeExceptionally(failure);
                    else result.complete(Boolean.TRUE.equals(success));
                });
            }, () -> result.complete(false));
        }, () -> result.complete(false));
        return result;
    }

    private boolean visible(Player viewer, Player target) {
        return target != null && Bukkit.getPlayer(target.getUniqueId()) == target && viewer.canSee(target)
                && (!users.vanishProtected(target.getUniqueId()) || viewer.hasPermission("essentialsdx.vanish.see"));
    }
}

