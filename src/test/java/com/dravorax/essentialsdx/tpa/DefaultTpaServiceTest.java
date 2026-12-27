package com.dravorax.essentialsdx.tpa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.api.service.TpaService.Direction;
import com.dravorax.essentialsdx.api.service.TpaService.RequestResult;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.bukkit.entity.Player;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class DefaultTpaServiceTest {
    @Test
    void requestCanOnlyBeAcceptedOnceUnderConcurrency() throws Exception {
        final MutableClock clock = new MutableClock();
        final DefaultTpaService service = new DefaultTpaService(Duration.ofSeconds(60), clock);
        final Player sender = player("Sender");
        final Player target = player("Target");
        assertEquals(RequestResult.CREATED, service.request(sender, target, Direction.TO_TARGET));

        try (var executor = Executors.newFixedThreadPool(8)) {
            final Callable<Boolean> accept = () -> service.accept(target, "Sender").isPresent();
            final var futures = executor.invokeAll(java.util.Collections.nCopies(32, accept));
            final long accepted = futures.stream().filter(future -> {
                try {
                    return future.get();
                } catch (final Exception exception) {
                    throw new AssertionError(exception);
                }
            }).count();
            assertEquals(1L, accepted);
        }
        assertEquals(0, service.activeCount());
    }

    @Test
    void secondOutgoingRequestReplacesFirst() {
        final DefaultTpaService service = new DefaultTpaService(Duration.ofSeconds(60), new MutableClock());
        final Player sender = player("Sender");
        final Player first = player("First");
        final Player second = player("Second");
        assertEquals(RequestResult.CREATED, service.request(sender, first, Direction.TO_TARGET));
        assertEquals(RequestResult.REPLACED, service.request(sender, second, Direction.TARGET_TO_SENDER));
        assertTrue(service.pendingFor(first.getUniqueId()).isEmpty());
        assertEquals(1, service.pendingFor(second.getUniqueId()).size());
    }

    @Test
    void expiredRequestsArePurged() {
        final MutableClock clock = new MutableClock();
        final DefaultTpaService service = new DefaultTpaService(Duration.ofSeconds(5), clock);
        final Player sender = player("Sender");
        final Player target = player("Target");
        service.request(sender, target, Direction.TO_TARGET);
        clock.advance(Duration.ofSeconds(6));
        assertTrue(service.pendingFor(target.getUniqueId()).isEmpty());
        assertEquals(0, service.activeCount());
    }

    @Test
    void simultaneousReplacementsLeaveOnlyOneOutgoingRequest() throws Exception {
        final DefaultTpaService service = new DefaultTpaService(Duration.ofSeconds(60), new MutableClock());
        final Player sender = player("Sender");
        final Player target = player("Target");
        try (var executor = Executors.newFixedThreadPool(8)) {
            final Callable<RequestResult> request = () -> service.request(sender, target, Direction.TO_TARGET);
            final var results = executor.invokeAll(java.util.Collections.nCopies(64, request));
            int created = 0;
            for (var result : results) if (result.get() == RequestResult.CREATED) created++;
            assertEquals(1, created);
        }
        assertEquals(1, service.activeCount());
        assertEquals(1, service.pendingFor(target.getUniqueId()).size());
        assertTrue(service.cancelOutgoing(sender));
        assertEquals(0, service.activeCount());
    }

    @Test
    void staleReviewedDirectionCannotAcceptOrDenyReplacement() {
        final DefaultTpaService service = new DefaultTpaService(Duration.ofSeconds(60), new MutableClock());
        final Player sender = player("Sender");
        final Player target = player("Target");
        service.request(sender, target, Direction.TO_TARGET);
        final var reviewed = service.pendingFor(target.getUniqueId()).getFirst();
        service.request(sender, target, Direction.TARGET_TO_SENDER);
        assertTrue(service.acceptReviewed(target, reviewed).isEmpty());
        assertTrue(service.denyReviewed(target, reviewed).isEmpty());
        assertEquals(1, service.activeCount());
        final var current = service.pendingFor(target.getUniqueId()).getFirst();
        assertEquals(Direction.TARGET_TO_SENDER, service.acceptReviewed(target, current).orElseThrow().direction());
        assertTrue(service.acceptReviewed(target, current).isEmpty());
    }

    @Test
    void reviewedResolutionChecksTargetAndExactExpiry() {
        final MutableClock clock = new MutableClock();
        final DefaultTpaService service = new DefaultTpaService(Duration.ofSeconds(5), clock);
        final Player target = player("Target");
        service.request(player("Sender"), target, Direction.TO_TARGET);
        final var reviewed = service.pendingFor(target.getUniqueId()).getFirst();
        assertTrue(service.acceptReviewed(player("Stranger"), reviewed).isEmpty());
        assertEquals(1, service.activeCount());
        clock.advance(Duration.ofSeconds(5));
        assertTrue(service.acceptReviewed(target, reviewed).isEmpty());
        assertEquals(0, service.activeCount());
    }

    @Test
    void serviceRateLimitCoversGuiRequestsAndExpiresAtBoundary() {
        final MutableClock clock = new MutableClock();
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final YamlConfiguration config = new YamlConfiguration();
        config.set("tpa-rate.maximum", 2);
        config.set("tpa-rate.window-seconds", 5);
        when(configs.file("modules/antiabuse/config.yml")).thenReturn(config);
        final DefaultTpaService service = new DefaultTpaService(Duration.ofSeconds(60), clock, configs);
        final Player sender = player("Sender");
        final Player target = player("Target");
        assertEquals(RequestResult.CREATED, service.request(sender, target, Direction.TO_TARGET));
        assertEquals(RequestResult.REPLACED, service.request(sender, target, Direction.TO_TARGET));
        assertEquals(RequestResult.RATE_LIMITED, service.request(sender, target, Direction.TO_TARGET));
        assertEquals(1, service.activeCount());
        clock.advance(Duration.ofSeconds(5));
        assertEquals(RequestResult.REPLACED, service.request(sender, target, Direction.TO_TARGET));
        service.removePlayer(sender.getUniqueId());
        assertEquals(0, service.activeCount());
        assertEquals(RequestResult.CREATED, service.request(sender, target, Direction.TO_TARGET));
    }

    private static Player player(final String name) {
        final Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getName()).thenReturn(name);
        return player;
    }

    private static final class MutableClock extends Clock {
        private Instant instant = Instant.parse("2026-01-01T00:00:00Z");

        void advance(final Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
