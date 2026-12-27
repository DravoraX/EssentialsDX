package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.moderation.PunishmentRecord;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Durable jail records and their effective shared status. */
final class RegionalJailStore {
    private static final RegionalRestrictionStore.Family FAMILY = RegionalRestrictionStore.Family.JAIL;

    /** Zero remaining clears the status. Negative remaining time means permanent. */
    record Snapshot(PunishmentRecord active, long remainingMillis) {
        static final Snapshot CLEAR = new Snapshot(null, 0);
    }

    record Actor(UUID id, String name, FencedPlayerWrite authority) implements RegionalRestrictionStore.Binding {
        Actor { name = RegionalRestrictionStore.actorName(id, name, authority); }
    }

    record Target(UUID id, String name, FencedPlayerWrite authority) implements RegionalRestrictionStore.Binding {
        Target {
            name = RegionalRestrictionStore.targetName(id, name);
            Objects.requireNonNull(authority, "Jail changes require the target's current worker lease");
        }
    }

    record Revocation(int count, Snapshot snapshot) { }

    record Movement(RegionalFreezeStore.Snapshot freeze, Snapshot jail) { }

    private final RegionalLedger ledger;
    private final RegionalRestrictionStore store;

    RegionalJailStore(RegionalLedger ledger) {
        this.ledger = ledger;
        store = new RegionalRestrictionStore(ledger, FAMILY);
    }

    static void initialize(Connection connection) throws SQLException {
        RegionalRestrictionStore.initialize(connection, FAMILY);
    }

    Snapshot read(UUID player) {
        return snapshot(store.read(player));
    }

    Movement readMovement(UUID player, boolean includeFreeze, boolean includeJail) {
        if (!includeFreeze && !includeJail) return new Movement(RegionalFreezeStore.Snapshot.CLEAR, Snapshot.CLEAR);
        return ledger.transaction(connection -> new Movement(
                includeFreeze ? RegionalFreezeStore.snapshot(RegionalRestrictionStore.read(connection, player,
                        RegionalRestrictionStore.Family.FREEZE)) : RegionalFreezeStore.Snapshot.CLEAR,
                includeJail ? snapshot(RegionalRestrictionStore.read(connection, player, FAMILY)) : Snapshot.CLEAR));
    }

    Snapshot apply(UUID operation, Actor actor, Target target, long durationMillis, String reason, String evidence,
                   BooleanSupplier current) {
        return snapshot(store.apply(operation, actor, target, PunishmentType.JAIL, durationMillis, reason, evidence, current));
    }

    Snapshot apply(UUID operation, Actor actor, Target target, long durationMillis, String reason, String evidence,
                   RegionalPunishmentStore.PresetReview preset, BooleanSupplier current) {
        return snapshot(store.apply(operation, actor, target, PunishmentType.JAIL,
                durationMillis, reason, evidence, preset, current));
    }

    Revocation revoke(UUID operation, Actor actor, Target target, String reason, BooleanSupplier current) {
        var result = store.revoke(operation, actor, target, reason, current);
        return new Revocation(result.count(), snapshot(result.snapshot()));
    }

    private static Snapshot snapshot(RegionalRestrictionStore.Snapshot value) {
        return value.active() == null ? Snapshot.CLEAR : new Snapshot(value.active(), value.remainingMillis());
    }
}
