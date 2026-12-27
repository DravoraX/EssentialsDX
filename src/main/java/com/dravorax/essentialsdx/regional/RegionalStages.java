package com.dravorax.essentialsdx.regional;

import java.util.Objects;
import java.util.concurrent.*;
import java.util.function.Supplier;

final class RegionalStages {
    private RegionalStages() { }
    /** Timeout the observer, never mutate/cancel a provider-owned future. Read-only calls only. */
    static <T> CompletableFuture<T> read(Supplier<CompletionStage<T>> invocation) {
        return read(invocation, 3, TimeUnit.SECONDS);
    }

    static <T> CompletableFuture<T> read(Supplier<CompletionStage<T>> invocation, long timeout, TimeUnit unit) {
        var copy = new CompletableFuture<T>();
        try { Objects.requireNonNull(invocation.get(), "Null API stage").whenComplete((value, error) -> {
            if (error != null) copy.completeExceptionally(error); else if (value == null) copy.completeExceptionally(new IllegalStateException("Null API response")); else copy.complete(value);
        }); } catch (RuntimeException error) { copy.completeExceptionally(error); }
        return copy.orTimeout(timeout, unit);
    }
}
