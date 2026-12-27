package com.dravorax.essentialsdx.rtp;

import java.util.concurrent.atomic.AtomicInteger;

/** A cancelled native chunk request still occupies capacity until its future settles. */
final class RtpAdmission {
    private final AtomicInteger occupied = new AtomicInteger();

    Lease acquire(int limit) {
        for (;;) {
            int current = occupied.get();
            if (current >= limit) return null;
            if (occupied.compareAndSet(current, current + 1)) return new Lease();
        }
    }

    int occupied() { return occupied.get(); }

    final class Lease implements AutoCloseable {
        private int io;
        private boolean closed, released;
        synchronized boolean beginIo() {
            if (closed) return false;
            io++; return true;
        }
        synchronized void endIo() {
            if (io <= 0) throw new IllegalStateException("Unbalanced RTP chunk completion");
            io--; releaseIfFinished();
        }
        @Override public synchronized void close() { closed = true; releaseIfFinished(); }
        private void releaseIfFinished() {
            if (closed && io == 0 && !released) { released = true; occupied.decrementAndGet(); }
        }
    }
}
