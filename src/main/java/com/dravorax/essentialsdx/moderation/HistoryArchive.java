package com.dravorax.essentialsdx.moderation;

import java.util.Objects;
import java.util.UUID;

/** Append-only visibility audit. Never changes enforcement or escalation inputs. */
public record HistoryArchive(UUID punishmentId, UUID operationId, UUID playerId, UUID actorId,
                             String actorName, String reason, long archivedAt) {
    public HistoryArchive {
        Objects.requireNonNull(punishmentId);
        Objects.requireNonNull(operationId);
        Objects.requireNonNull(playerId);
        Objects.requireNonNull(actorId);
        actorName = CaseRecord.text(actorName, 64, false);
        reason = CaseRecord.text(reason, 1000, false);
        if (archivedAt <= 0) throw new IllegalArgumentException("Archive timestamp must be positive");
    }
}
