package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.moderation.PunishmentRecord;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Durable account ban records and their effective shared status. */
final class RegionalBanStore {
    private static final RegionalRestrictionStore.Family FAMILY = RegionalRestrictionStore.Family.BAN;

    /** A null punishment with zero remaining clears the status. Negative remaining time means permanent. */
    record Snapshot(PunishmentRecord active, long remainingMillis) {
        static final Snapshot CLEAR = new Snapshot(null, 0);
    }

    record Actor(UUID id, String name, FencedPlayerWrite authority) implements RegionalRestrictionStore.Binding {
        Actor { name = RegionalRestrictionStore.actorName(id, name, authority); }
    }

    /** A missing authority is accepted only for an authenticated console revocation. */
    record Target(UUID id, String name, FencedPlayerWrite authority) implements RegionalRestrictionStore.Binding {
        Target {
            name = RegionalRestrictionStore.targetName(id, name);
        }
    }

    record Revocation(int count, Snapshot snapshot) { }

    private final RegionalRestrictionStore store;

    RegionalBanStore(RegionalLedger ledger) {
        store = new RegionalRestrictionStore(ledger, FAMILY);
    }

    static void initialize(Connection connection) throws SQLException {
        RegionalRestrictionStore.initialize(connection, FAMILY);
    }

    Snapshot read(UUID player) {
        return snapshot(store.read(player));
    }

    /** An indexed, nonlocking read suitable for the separate login connection pool. */
    static Snapshot read(Connection connection, UUID player) throws SQLException {
        return snapshot(RegionalRestrictionStore.read(connection, player, FAMILY));
    }

    Snapshot apply(UUID operation, Actor actor, Target target, PunishmentType type, long durationMillis,
                   String reason, String evidence, BooleanSupplier current) {
        return snapshot(store.apply(operation, actor, target, type, durationMillis, reason, evidence, current));
    }

    Snapshot apply(UUID operation, Actor actor, Target target, PunishmentType type, long durationMillis,
                   String reason, String evidence, RegionalPunishmentStore.PresetReview preset, BooleanSupplier current) {
        return snapshot(store.apply(operation, actor, target, type,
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

