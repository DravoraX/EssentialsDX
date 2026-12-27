package com.dravorax.essentialsdx.platform;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Bounded main-thread fallback work. The dispatcher must schedule for a later tick. */
final class TickWorkQueue implements AutoCloseable {
    private final Consumer<Runnable> dispatch;
    private final int capacity;
    private final ArrayDeque<Work> pending = new ArrayDeque<>();
    private boolean scheduled, closed;

    TickWorkQueue(int capacity, Consumer<Runnable> dispatch) {
        if (capacity < 1) throw new IllegalArgumentException("capacity");
        this.capacity = capacity;
        this.dispatch = java.util.Objects.requireNonNull(dispatch);
    }

    CompletableFuture<Boolean> submit(Supplier<Boolean> action) {
        var work = new Work(java.util.Objects.requireNonNull(action), new CompletableFuture<>());
        boolean start;
        synchronized (this) {
            if (closed || pending.size() >= capacity) return CompletableFuture.completedFuture(false);
            pending.add(work);
            start = !scheduled;
            scheduled = true;
        }
        if (start) schedule();
        return work.result;
    }

    private void schedule() {
        try { dispatch.accept(this::tick); }
        catch (RuntimeException failure) { failPending(failure); }
    }

    private void tick() {
        Work work;
        synchronized (this) {
            if (closed) return;
            work = pending.poll();
        }
        if (work != null && !work.result.isDone()) {
            try { work.result.complete(Boolean.TRUE.equals(work.action.get())); }
            catch (RuntimeException failure) { work.result.completeExceptionally(failure); }
        }
        boolean more;
        synchronized (this) {
            more = !closed && !pending.isEmpty();
            if (!more) scheduled = false;
        }
        if (more) schedule();
    }

    private void failPending(RuntimeException failure) {
        java.util.List<Work> rejected;
        synchronized (this) {
            rejected = new ArrayList<>(pending);
            pending.clear();
            scheduled = false;
        }
        rejected.forEach(work -> work.result.completeExceptionally(failure));
    }

    @Override public void close() {
        java.util.List<Work> rejected;
        synchronized (this) {
            closed = true;
            rejected = new ArrayList<>(pending);
            pending.clear();
        }
        rejected.forEach(work -> work.result.complete(false));
    }

    private record Work(Supplier<Boolean> action, CompletableFuture<Boolean> result) { }
}
