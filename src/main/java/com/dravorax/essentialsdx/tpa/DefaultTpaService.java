package com.dravorax.essentialsdx.tpa;

import com.dravorax.essentialsdx.api.service.TpaService;
import com.dravorax.essentialsdx.antiabuse.WindowRateLimiter;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.entity.Player;

public final class DefaultTpaService implements TpaService {
    private final Duration expiry;
    private final Clock clock;
    private final ConcurrentHashMap<UUID, Request> requests = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, UUID> outgoing = new ConcurrentHashMap<>();
    private final WindowRateLimiter rate = new WindowRateLimiter();
    private final ConfigurationManager configurations;

    public DefaultTpaService(final Duration expiry) {
        this(expiry, Clock.systemUTC(), null);
    }

    public DefaultTpaService(final Duration expiry, final ConfigurationManager configurations) {
        this(expiry, Clock.systemUTC(), configurations);
    }

    DefaultTpaService(final Duration expiry, final Clock clock) {
        this(expiry, clock, null);
    }

    DefaultTpaService(final Duration expiry, final Clock clock, final ConfigurationManager configurations) {
        if (expiry.isNegative() || expiry.isZero()) {
            throw new IllegalArgumentException("expiry must be positive");
        }
        this.expiry = expiry;
        this.clock = clock;
        this.configurations = configurations;
    }

    @Override
    public synchronized RequestResult request(final Player sender, final Player target, final Direction direction) {
        if (sender.getUniqueId().equals(target.getUniqueId())) {
            return RequestResult.SELF;
        }
        if (configurations != null && !sender.hasPermission("essentialsdx.antiabuse.bypass")) {
            final var config = configurations.file("modules/antiabuse/config.yml");
            if (config.getBoolean("enabled", true) && config.getBoolean("tpa-rate.enabled", true)
                    && !rate.allow(sender.getUniqueId(), clock.millis(),
                    Math.max(1L, Math.min(86_400L, config.getLong("tpa-rate.window-seconds", 30L))) * 1000L,
                    Math.max(1, Math.min(10_000, config.getInt("tpa-rate.maximum", 5))))) {
                return RequestResult.RATE_LIMITED;
            }
        }
        purgeExpired();
        final UUID id = UUID.randomUUID();
        final PendingRequest pending = new PendingRequest(
                id,
                sender.getUniqueId(),
                sender.getName(),
                target.getUniqueId(),
                target.getName(),
                direction,
                clock.millis() + expiry.toMillis()
        );
        final Request request = new Request(pending);
        final UUID replacedId = outgoing.put(sender.getUniqueId(), id);
        final boolean replaced = replacedId != null && remove(replacedId, Lifecycle.CANCELLED).isPresent();
        requests.put(id, request);
        return replaced ? RequestResult.REPLACED : RequestResult.CREATED;
    }

    @Override
    public Optional<PendingRequest> accept(final Player target, final String senderName) {
        return resolve(target.getUniqueId(), senderName, Lifecycle.ACCEPTED);
    }

    @Override
    public Optional<PendingRequest> deny(final Player target, final String senderName) {
        return resolve(target.getUniqueId(), senderName, Lifecycle.DENIED);
    }

    @Override
    public Optional<PendingRequest> acceptReviewed(final Player target, final PendingRequest reviewed) {
        return resolveReviewed(target.getUniqueId(), reviewed, Lifecycle.ACCEPTED);
    }

    @Override
    public Optional<PendingRequest> denyReviewed(final Player target, final PendingRequest reviewed) {
        return resolveReviewed(target.getUniqueId(), reviewed, Lifecycle.DENIED);
    }

    private synchronized Optional<PendingRequest> resolveReviewed(final UUID target,
                                                                 final PendingRequest reviewed,
                                                                 final Lifecycle resolution) {
        if (reviewed == null || !target.equals(reviewed.targetId())) return Optional.empty();
        final Request request = requests.get(reviewed.id());
        if (request == null || !request.data.equals(reviewed)) return Optional.empty();
        if (request.data.expiresAtEpochMilli() <= clock.millis()) {
            remove(reviewed.id(), Lifecycle.EXPIRED);
            return Optional.empty();
        }
        return remove(reviewed.id(), resolution);
    }

    @Override
    public synchronized boolean cancelOutgoing(final Player sender) {
        final UUID id = outgoing.remove(sender.getUniqueId());
        return id != null && remove(id, Lifecycle.CANCELLED).isPresent();
    }

    @Override
    public synchronized void removePlayer(final UUID playerId) {
        requests.values().stream()
                .filter(request -> request.data.senderId().equals(playerId) || request.data.targetId().equals(playerId))
                .map(request -> request.data.id())
                .toList()
                .forEach(id -> remove(id, Lifecycle.CANCELLED));
        outgoing.remove(playerId);
        rate.remove(playerId);
    }

    @Override
    public List<PendingRequest> pendingFor(final UUID targetId) {
        purgeExpired();
        return requests.values().stream()
                .filter(Request::pending)
                .map(request -> request.data)
                .filter(request -> request.targetId().equals(targetId))
                .sorted(Comparator.comparingLong(PendingRequest::expiresAtEpochMilli).reversed())
                .toList();
    }

    public int activeCount() {
        purgeExpired();
        return requests.size();
    }

    private Optional<PendingRequest> resolve(final UUID target, final String senderName, final Lifecycle resolution) {
        final String normalizedSender = senderName == null ? null : senderName.toLowerCase(Locale.ROOT);
        final Optional<Request> candidate = pendingFor(target).stream()
                .filter(request -> normalizedSender == null
                        || request.senderName().toLowerCase(Locale.ROOT).equals(normalizedSender))
                .map(request -> requests.get(request.id()))
                .filter(java.util.Objects::nonNull)
                .findFirst();
        return candidate.flatMap(request -> remove(request.data.id(), resolution));
    }

    private synchronized Optional<PendingRequest> remove(final UUID id, final Lifecycle resolution) {
        final Request request = requests.get(id);
        if (request == null || !request.lifecycle.compareAndSet(Lifecycle.PENDING, resolution)) {
            return Optional.empty();
        }
        requests.remove(id, request);
        outgoing.remove(request.data.senderId(), id);
        return Optional.of(request.data);
    }

    private void purgeExpired() {
        final long now = clock.millis();
        final List<UUID> expired = new ArrayList<>();
        requests.forEach((id, request) -> {
            if (request.data.expiresAtEpochMilli() <= now) {
                expired.add(id);
            }
        });
        expired.forEach(id -> remove(id, Lifecycle.EXPIRED));
    }

    private enum Lifecycle { PENDING, ACCEPTED, DENIED, CANCELLED, EXPIRED }

    private static final class Request {
        private final PendingRequest data;
        private final AtomicReference<Lifecycle> lifecycle = new AtomicReference<>(Lifecycle.PENDING);

        private Request(final PendingRequest data) {
            this.data = data;
        }

        private boolean pending() {
            return lifecycle.get() == Lifecycle.PENDING;
        }
    }
}
