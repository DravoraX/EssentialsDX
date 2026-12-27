package com.dravorax.essentialsdx.regional;

import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Supplier;

/** Fixed-size striped gates: capture and writes for a player share one FIFO. */
final class PlayerWriteQueue implements AutoCloseable {
    private final ThreadPoolExecutor[] stripes = new ThreadPoolExecutor[4];
    private CompletableFuture<Void> drained;
    private CompletableFuture<Void> cleaned;
    PlayerWriteQueue() {
        for (int i = 0; i < stripes.length; i++) stripes[i] = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(64), Thread.ofPlatform().daemon(true).name("EssentialsDX-region-db-" + i).factory(), new ThreadPoolExecutor.AbortPolicy());
    }
    <T> CompletableFuture<T> submit(UUID player, Supplier<T> work) {
        var result = new CompletableFuture<T>();
        try { stripes[(player.hashCode() & Integer.MAX_VALUE) % stripes.length].execute(() -> {
            try { result.complete(work.get()); } catch (Throwable failure) { result.completeExceptionally(failure); }
        }); } catch (RejectedExecutionException rejected) { result.completeExceptionally(rejected); }
        return result;
    }
    /** Initiates shutdown once; accepted writes retain their FIFO and complete before cleanup. */
    synchronized CompletableFuture<Void> closeAfterDrain(Runnable cleanup) {
        if (cleaned == null) cleaned = drain().thenRun(cleanup);
        return cleaned;
    }
    private synchronized CompletableFuture<Void> drain() {
        if (drained != null) return drained;
        drained = new CompletableFuture<>();
        for (var stripe : stripes) stripe.shutdown();
        Thread.ofPlatform().daemon(true).name("EssentialsDX-region-db-drain").start(() -> {
            boolean interrupted = false;
            for (var stripe : stripes) {
                boolean terminated = false;
                while (!terminated) try { terminated = stripe.awaitTermination(1, TimeUnit.DAYS); }
                catch (InterruptedException ignored) { interrupted = true; }
            }
            drained.complete(null);
            if (interrupted) Thread.currentThread().interrupt();
        });
        return drained;
    }
    @Override public void close() {
        awaitDrain(drain());
    }
    static void awaitDrain(CompletableFuture<Void> completion) {
        try { completion.get(10, TimeUnit.SECONDS); }
        catch (TimeoutException timeout) { throw new IllegalStateException("Regional writes still draining; cleanup will run after they settle", timeout); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
        catch (ExecutionException failure) { throw new IllegalStateException("Regional database cleanup failed", failure.getCause()); }
    }
}
