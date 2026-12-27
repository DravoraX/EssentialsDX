package com.dravorax.essentialsdx.moderation;

import java.util.Objects;
import java.util.UUID;

public record PunishmentRecord(
        UUID id,
        UUID playerId,
        String playerName,
        UUID staffId,
        String staffName,
        PunishmentType type,
        String reason,
        long durationMillis,
        long createdAtEpochMilli,
        long expiresAtEpochMilli,
        String ipHash,
        String evidence,
        boolean active,
        long revokedAtEpochMilli,
        String revokedBy,
        String offenceId,
        String revokedById,
        String revocationReason
) {
    public PunishmentRecord(UUID id, UUID playerId, String playerName, UUID staffId, String staffName,
                            PunishmentType type, String reason, long durationMillis, long createdAtEpochMilli,
                            long expiresAtEpochMilli, String ipHash, String evidence, boolean active,
                            long revokedAtEpochMilli, String revokedBy) {
        this(id, playerId, playerName, staffId, staffName, type, reason, durationMillis, createdAtEpochMilli,
                expiresAtEpochMilli, ipHash, evidence, active, revokedAtEpochMilli, revokedBy, "", "", "");
    }
    public PunishmentRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(playerName, "playerName");
        Objects.requireNonNull(staffId, "staffId");
        Objects.requireNonNull(staffName, "staffName");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(reason, "reason");
        ipHash = ipHash == null ? "" : ipHash;
        evidence = evidence == null ? "" : evidence;
        revokedBy = revokedBy == null ? "" : revokedBy;
        offenceId = offenceId == null ? "" : offenceId;
        revokedById = revokedById == null ? "" : revokedById;
        revocationReason = revocationReason == null ? "" : revocationReason;
        if (durationMillis < 0 || createdAtEpochMilli < 0 || expiresAtEpochMilli < 0) {
            throw new IllegalArgumentException("punishment times cannot be negative");
        }
    }

    public boolean effectiveAt(final long now) {
        return active && (expiresAtEpochMilli == 0L || expiresAtEpochMilli > now);
    }

    public PunishmentRecord revoked(final String staffName, final long now) {
        return revoked(staffName, "", "Legacy revocation (no reason recorded)", now);
    }

    public PunishmentRecord revoked(final String staffName, final String staffId, final String reason, final long now) {
        return new PunishmentRecord(id, playerId, playerName, this.staffId, this.staffName, type, this.reason,
                durationMillis, createdAtEpochMilli, expiresAtEpochMilli, ipHash, evidence,
                false, now, staffName, offenceId, staffId, reason);
    }
}
