package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;

class RegionalStagesTest {
    @Test void boundedObserverNeverTimesOutOrCancelsTheProviderOwnedFuture() throws Exception {
        var provider = new CompletableFuture<String>(); var bounded = RegionalStages.read(() -> provider);
        var error = assertThrows(ExecutionException.class, () -> bounded.get(5,TimeUnit.SECONDS)); assertInstanceOf(TimeoutException.class,error.getCause());
        assertFalse(provider.isDone()); provider.complete("late"); assertEquals("late",provider.get());
    }
    @Test void thrownNullStageAndNullResponseBecomeSettledFailures() {
        assertThrows(CompletionException.class, () -> RegionalStages.read(() -> { throw new IllegalStateException(); }).join());
        assertThrows(CompletionException.class, () -> RegionalStages.read(() -> null).join());
        assertThrows(CompletionException.class, () -> RegionalStages.read(() -> CompletableFuture.completedFuture(null)).join());
    }
}
