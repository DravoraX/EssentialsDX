package com.dravorax.essentialsdx.rtp;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class RtpAdmissionTest {
    @Test void closedLeaseRetainsSlotUntilUncancellableIoSettles() {
        var budget = new RtpAdmission(); var lease = budget.acquire(1);
        assertNotNull(lease); assertTrue(lease.beginIo()); assertNull(budget.acquire(1));
        lease.close(); lease.close(); assertFalse(lease.beginIo()); assertEquals(1, budget.occupied());
        lease.endIo(); assertEquals(0, budget.occupied()); lease.close();
        assertEquals(0, budget.occupied()); assertNotNull(budget.acquire(1));
    }

    @Test void concurrentAdmissionCannotExceedLimit() throws Exception {
        var budget = new RtpAdmission(); var leases = new java.util.concurrent.ConcurrentLinkedQueue<RtpAdmission.Lease>();
        try (var workers = java.util.concurrent.Executors.newFixedThreadPool(8)) {
            var tasks = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 500; i++) tasks.add(workers.submit(() -> {
                var lease = budget.acquire(8); if (lease != null) leases.add(lease);
            }));
            for (var task : tasks) task.get();
        }
        assertEquals(8, leases.size()); assertEquals(8, budget.occupied());
        leases.forEach(RtpAdmission.Lease::close); assertEquals(0, budget.occupied());
    }
}
