package com.dravorax.essentialsdx.api.service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.entity.Player;

public interface TpaService {
    RequestResult request(Player sender, Player target, Direction direction);

    Optional<PendingRequest> accept(Player target, String senderName);

    Optional<PendingRequest> deny(Player target, String senderName);

    /** Resolves only the immutable request the player reviewed, never a newer request with the same sender name. */
    default Optional<PendingRequest> acceptReviewed(final Player target, final PendingRequest reviewed) {
        return Optional.empty();
    }

    /** Providers must override atomically; the safe fallback leaves an unrecognized request untouched. */
    default Optional<PendingRequest> denyReviewed(final Player target, final PendingRequest reviewed) {
        return Optional.empty();
    }

    boolean cancelOutgoing(Player sender);

    void removePlayer(UUID playerId);

    List<PendingRequest> pendingFor(UUID targetId);

    enum Direction { TO_TARGET, TARGET_TO_SENDER }

    enum RequestResult { CREATED, REPLACED, SELF, RATE_LIMITED }

    record PendingRequest(UUID id, UUID senderId, String senderName, UUID targetId,
                          String targetName, Direction direction, long expiresAtEpochMilli) { }
}
