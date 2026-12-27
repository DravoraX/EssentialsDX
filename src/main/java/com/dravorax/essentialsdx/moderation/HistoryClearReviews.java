package com.dravorax.essentialsdx.moderation;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Bounded, one-use reviews contain no Bukkit objects and expire after one minute. */
final class HistoryClearReviews {
    record Review(UUID token, UUID target, long revision, long expires, String reason, List<PunishmentRecord> records,
                  java.util.Set<UUID> selected) { }
    private final Map<UUID, Review> reviews = new HashMap<>();

    synchronized Review create(UUID actor, UUID target, long revision, String reason, List<PunishmentRecord> records, long now) {
        reviews.values().removeIf(review -> now - review.expires() >= 0);
        if (records.size() > 1000) throw new ModerationDeniedException("More than 1000 visible records: owner storage review required.");
        if (!reviews.containsKey(actor) && reviews.size() >= 128) throw new ModerationDeniedException("History reviews are busy. Retry in one minute.");
        long reviewedAt = System.currentTimeMillis();
        var selected = records.stream().filter(record -> !record.effectiveAt(reviewedAt)).map(PunishmentRecord::id)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        var review = new Review(UUID.randomUUID(), target, revision, now + java.util.concurrent.TimeUnit.SECONDS.toNanos(60),
                CaseRecord.text(reason, 1000, false), List.copyOf(records), selected);
        reviews.put(actor, review);
        return review;
    }

    synchronized Review take(UUID actor, UUID target, long revision, String token, long now) {
        var review = reviews.remove(actor);
        if (review == null || now - review.expires() >= 0 || !review.target().equals(target)
                || review.revision() != revision || !review.token().toString().equals(token))
            throw new ModerationDeniedException("Confirmation missing, expired or changed. Review /clearhistory again.");
        return review;
    }
}
