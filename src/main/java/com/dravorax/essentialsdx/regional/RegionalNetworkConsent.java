package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.DravoraMultiRegionApi;
import com.dravora.multiregion.api.network.TeleportRequest;
import com.dravora.multiregion.api.network.TeleportRequestKind;
import com.dravora.multiregion.api.player.FencedPlayerWrite;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

/** Binds the SDK's name-based accept to the exact invitation the recipient approved. */
final class RegionalNetworkConsent {
    private final DravoraMultiRegionApi api;
    private final RegionalLedger ledger;
    private final PlayerWriteQueue writes;
    private long nextPrune = System.nanoTime();

    RegionalNetworkConsent(DravoraMultiRegionApi api, RegionalLedger ledger, PlayerWriteQueue writes) {
        this.api = api;
        this.ledger = ledger;
        this.writes = writes;
        ledger.transaction(c -> {
            try (var statement = c.createStatement()) {
                statement.execute("SELECT pg_advisory_xact_lock(1942218501)");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS edx_region_tpa_approval (
                            request_id UUID PRIMARY KEY, sender_id UUID NOT NULL, target_id UUID NOT NULL,
                            here BOOLEAN NOT NULL, target_session UUID NOT NULL, target_token BIGINT NOT NULL,
                            expires TIMESTAMPTZ NOT NULL, claimed BOOLEAN NOT NULL DEFAULT FALSE)
                        """);
                statement.execute("CREATE INDEX IF NOT EXISTS edx_region_tpa_approval_expiry ON edx_region_tpa_approval(expires)");
            }
            return null;
        });
    }

    CompletionStage<Boolean> approve(TeleportRequest request, FencedPlayerWrite authority) {
        UUID recipient = request.targetId();
        return writes.submit(recipient, () -> {
            if (!current(recipient, authority)) return false;
            return ledger.transaction(c -> {
                RegionalLedger.fence(c, recipient, authority);
                try (var statement = c.prepareStatement("""
                        INSERT INTO edx_region_tpa_approval
                            (request_id,sender_id,target_id,here,target_session,target_token,expires)
                        SELECT ?,?,?,?,?,?,LEAST(?,clock_timestamp()+INTERVAL '1 minute')
                        WHERE clock_timestamp()<?
                        ON CONFLICT DO NOTHING
                        """)) {
                    var expiry = OffsetDateTime.ofInstant(request.expires(), ZoneOffset.UTC);
                    statement.setObject(1, request.id());
                    statement.setObject(2, request.senderId());
                    statement.setObject(3, recipient);
                    statement.setBoolean(4, request.kind() == TeleportRequestKind.TPAHERE);
                    statement.setObject(5, authority.sessionId());
                    statement.setLong(6, authority.fencingToken());
                    statement.setObject(7, expiry);
                    statement.setObject(8, expiry);
                    return statement.executeUpdate() == 1;
                }
            });
        });
    }

    CompletionStage<Boolean> claim(TeleportRequest request, FencedPlayerWrite authority) {
        UUID mover = request.moverId();
        return writes.submit(mover, () -> {
            if (!current(mover, authority)) return false;
            return ledger.transaction(c -> {
                RegionalLedger.fence(c, mover, authority);
                try (var statement = c.prepareStatement("""
                        UPDATE edx_region_tpa_approval AS approval SET claimed=true
                        WHERE approval.request_id=? AND approval.sender_id=? AND approval.target_id=?
                        AND approval.here=? AND NOT approval.claimed AND approval.expires>clock_timestamp()
                        AND EXISTS (SELECT 1 FROM edx_region_authority AS owner
                            WHERE owner.player_id=approval.target_id AND owner.token=approval.target_token
                            AND owner.session_id=approval.target_session)
                        """)) {
                    statement.setObject(1, request.id());
                    statement.setObject(2, request.senderId());
                    statement.setObject(3, request.targetId());
                    statement.setBoolean(4, request.kind() == TeleportRequestKind.TPAHERE);
                    return statement.executeUpdate() == 1;
                }
            });
        });
    }

    private boolean current(UUID player, FencedPlayerWrite authority) {
        return api.authority().currentWrite(player).filter(authority::equals).isPresent();
    }

    // Called through the worker's serialized health gate. Small, bounded batches
    // allow multiple workers to clean receipts without waiting on one another.
    void pruneExpired() {
        long now = System.nanoTime();
        if (now - nextPrune < 0) return;
        nextPrune = now + TimeUnit.SECONDS.toNanos(10);
        ledger.transaction(c -> {
            try (var statement = c.createStatement()) {
                statement.executeUpdate("""
                        DELETE FROM edx_region_tpa_approval WHERE request_id IN (
                            SELECT request_id FROM edx_region_tpa_approval WHERE expires<=clock_timestamp()
                            ORDER BY expires LIMIT 2048 FOR UPDATE SKIP LOCKED)
                        """);
            }
            return null;
        });
    }
}
