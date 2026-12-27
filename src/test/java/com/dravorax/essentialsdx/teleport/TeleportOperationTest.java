package com.dravorax.essentialsdx.teleport;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TeleportOperationTest {
    private static final StoredLocation ORIGIN = new StoredLocation("world", 10.9, 64, -4.1, 0, 0, "local", null);
    private static final StoredLocation DESTINATION = new StoredLocation("world", 100, 70, 100, 0, 0, "local", null);

    @Test
    void detectsMeaningfulMovementWithoutCancellingForRotationOrPacketNoise() {
        final TeleportOperation operation = operation();
        final World world = world("world");
        // The Location contains no yaw/pitch comparison, so rotation alone remains allowed.
        assertFalse(operation.moved(new Location(world, 10.95, 64.05, -4.05, 180, 90), .10, .10));
        // This remains inside the original block but is a real walk and must cancel.
        assertTrue(operation.moved(new Location(world, 10.79, 64, -4.1), .10, .10));
        assertTrue(operation.moved(new Location(world, 10.9, 64.11, -4.1), .10, .10));
    }

    @Test
    void differentOrUnavailableWorldAlwaysCountsAsMovement() {
        final TeleportOperation operation = operation();
        assertTrue(operation.moved(new Location(world("other"), 10.9, 64, -4.1), .10, .10));
        assertTrue(operation.moved(null, .10, .10));
    }

    @Test void tinyBoundaryCrossingDoesNotCancelAndNonFinitePositionFailsClosed() {
        var origin = new StoredLocation("world", .99, 64, 0, 0, 0, "local", null);
        var operation = new TeleportOperation(UUID.randomUUID(), origin, DESTINATION, "test");
        var world = world("world");
        assertFalse(operation.moved(new Location(world, 1.01, 64, 0), .1, .1));
        assertTrue(operation.moved(new Location(world, Double.NaN, 64, 0), .1, .1));
        assertTrue(operation.moved(new Location(world, .99, Double.POSITIVE_INFINITY, 0), .1, .1));
        assertTrue(operation.moved(new Location(world, .99, 64, 0), Double.NaN, .1));
    }

    @Test
    void cancellationIsIdempotentAndCompletesFalse() {
        final TeleportOperation operation = operation();
        assertTrue(operation.cancel());
        assertFalse(operation.cancel());
        assertFalse(operation.completion().join());
    }

    @Test
    void transitionRequiresExpectedState() {
        final TeleportOperation operation = operation();
        assertFalse(operation.transition(TeleportState.VALIDATING, TeleportState.TELEPORTING));
        assertTrue(operation.transition(TeleportState.COUNTDOWN, TeleportState.VALIDATING));
    }

    @Test
    void cancelledOperationCannotBecomeSuccessfulOrResume() {
        final TeleportOperation operation = operation();
        assertTrue(operation.transition(TeleportState.COUNTDOWN, TeleportState.VALIDATING));
        assertTrue(operation.cancel());
        assertFalse(operation.finish(true));
        assertFalse(operation.finish(false));
        assertFalse(operation.transition(TeleportState.CANCELLED, TeleportState.TELEPORTING));
        operation.shutdown();
        assertEquals(TeleportState.CANCELLED, operation.state());
        assertFalse(operation.completion().join());
    }

    @Test
    void nativeMovementCannotBeCancelledAndCompletionIsMonotonic() {
        final TeleportOperation operation = operation();
        assertTrue(operation.transition(TeleportState.COUNTDOWN, TeleportState.VALIDATING));
        assertTrue(operation.transition(TeleportState.VALIDATING, TeleportState.TELEPORTING));
        assertFalse(operation.cancel());
        assertFalse(operation.completion().isDone());
        assertTrue(operation.finish(true));
        assertFalse(operation.finish(false));
        operation.shutdown();
        assertEquals(TeleportState.COMPLETED, operation.state());
        assertTrue(operation.completion().join());
    }

    @Test
    void shutdownSettlesInFlightFutureWithoutAcceptingLateSuccess() {
        final TeleportOperation operation = operation();
        operation.transition(TeleportState.COUNTDOWN, TeleportState.TELEPORTING);
        operation.shutdown();
        assertFalse(operation.completion().join());
        assertFalse(operation.finish(true));
        assertEquals(TeleportState.FAILED, operation.state());
    }

    private static TeleportOperation operation() {
        return new TeleportOperation(UUID.randomUUID(), ORIGIN, DESTINATION, "test");
    }

    private static World world(final String name) {
        final World world = mock(World.class);
        when(world.getName()).thenReturn(name);
        return world;
    }
}
