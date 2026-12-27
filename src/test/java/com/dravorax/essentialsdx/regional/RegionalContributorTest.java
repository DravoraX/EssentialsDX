package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.dravora.multiregion.api.player.PlayerDataRestoreContext;
import java.util.*;
import java.nio.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;

class RegionalContributorTest {
    @Test void markerIsReadOnlyExactBoundedAndBoundToPlayerTransferAndSchema() {
        var player = UUID.randomUUID(); var transfer = UUID.randomUUID(); var payload = RegionalContributor.marker(player, transfer);
        assertTrue(payload.isReadOnly()); assertEquals(40, payload.remaining()); RegionalContributor.validate(player, transfer, 1, payload); assertEquals(0, payload.position());
        assertThrows(IllegalArgumentException.class, () -> RegionalContributor.validate(UUID.randomUUID(), transfer, 1, payload));
        assertThrows(IllegalArgumentException.class, () -> RegionalContributor.validate(player, UUID.randomUUID(), 1, payload));
        assertThrows(IllegalArgumentException.class, () -> RegionalContributor.validate(player, transfer, 2, payload));
        assertThrows(IllegalArgumentException.class, () -> RegionalContributor.validate(player, transfer, 1, ByteBuffer.allocate(262145)));
        assertThrows(IllegalArgumentException.class, () -> RegionalContributor.validate(player, transfer, 1, null));
    }
    @Test void knownBanAbortsCaptureWithoutFlaggingTheStorageProvider() throws Exception {
        var ledger = mock(RegionalLedger.class);
        var frozen = new ArrayList<UUID>();
        var health = new java.util.concurrent.atomic.AtomicInteger();
        var player = UUID.randomUUID();
        try (var queue = new PlayerWriteQueue()) {
            var contributor = new RegionalContributor(queue, ledger, frozen::add, health::incrementAndGet, id -> false);
            assertThrows(ExecutionException.class,
                    () -> contributor.capture(player, UUID.randomUUID()).toCompletableFuture().get(5, TimeUnit.SECONDS));
            assertEquals(List.of(player), frozen);
            assertEquals(0, health.get());
            verifyNoInteractions(ledger);
        }
    }

    @Test void capturesSerializeAndRepeatedRestoreUsesSameDurableContext() throws Exception {
        var ledger = mock(RegionalLedger.class); var frozen = new ArrayList<UUID>(); var player = UUID.randomUUID(); var transfer = UUID.randomUUID();
        try (var queue = new PlayerWriteQueue()) {
            var contributor = new RegionalContributor(queue, ledger, frozen::add);
            var payload = contributor.capture(player, transfer).toCompletableFuture().get(5, TimeUnit.SECONDS); verify(ledger).barrier(); assertEquals(List.of(player), frozen);
            var context = new PlayerDataRestoreContext(transfer, UUID.randomUUID(), "sa-worker", "sa", 2, 5);
            contributor.restore(player, context, 1, payload).toCompletableFuture().get(5, TimeUnit.SECONDS);
            contributor.restore(player, context, 1, payload).toCompletableFuture().get(5, TimeUnit.SECONDS);
            verify(ledger, times(2)).restore(player, context); // SQL enforces replay idempotency, not a local cache.
            assertThrows(ExecutionException.class, () -> contributor.restore(player, context, 3, payload).toCompletableFuture().get());
            verifyNoMoreInteractions(ledger);
        }
    }
}
