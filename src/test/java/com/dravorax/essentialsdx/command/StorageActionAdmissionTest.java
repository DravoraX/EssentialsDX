package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class StorageActionAdmissionTest {
    @Test void oneActorHasNoWaitingQueueAndAClosedLeaseCannotRetireItsSuccessor() {
        var gate = new StorageActionAdmission(); UUID actor = UUID.randomUUID();
        var first = gate.tryAcquire(actor); assertNotNull(first);
        for (int request = 0; request < 1000; request++) assertNull(gate.tryAcquire(actor));
        assertEquals(1, gate.active()); first.close();
        var second = gate.tryAcquire(actor); assertNotNull(second); first.close();
        assertNull(gate.tryAcquire(actor)); assertEquals(1, gate.active()); second.close(); assertEquals(0, gate.active());
    }
    @Test void globalBudgetRejectsWithoutQueueingAndEveryPermitIsReusable() {
        var gate = new StorageActionAdmission(); var leases = new ArrayList<StorageActionAdmission.Lease>();
        for (int cycle = 0; cycle < 4; cycle++) {
            for (int actor = 0; actor < StorageActionAdmission.LIMIT; actor++) {
                var lease = gate.tryAcquire(UUID.randomUUID()); assertNotNull(lease); leases.add(lease);
            }
            assertEquals(StorageActionAdmission.LIMIT, gate.active()); assertNull(gate.tryAcquire(UUID.randomUUID()));
            leases.forEach(StorageActionAdmission.Lease::close); leases.clear(); assertEquals(0, gate.active());
        }
    }
    @Test void concurrentDistinctActorsNeverExceedTheBudget() throws Exception {
        var gate = new StorageActionAdmission(); var ready = new CountDownLatch(128); var release = new CountDownLatch(1);
        var admitted = new AtomicInteger();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var jobs = new ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 128; i++) jobs.add(workers.submit(() -> {
                var lease = gate.tryAcquire(UUID.randomUUID()); if (lease != null) admitted.incrementAndGet(); ready.countDown();
                try { assertTrue(release.await(10, TimeUnit.SECONDS)); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
                finally { if (lease != null) lease.close(); }
            }));
            try { assertTrue(ready.await(10, TimeUnit.SECONDS)); assertEquals(StorageActionAdmission.LIMIT, admitted.get());
                assertEquals(StorageActionAdmission.LIMIT, gate.active()); }
            finally { release.countDown(); }
            for (var job : jobs) job.get(10, TimeUnit.SECONDS);
        }
        assertEquals(0, gate.active());
    }
    @Test void nullOwnerDoesNotConsumeCapacity() {
        var gate = new StorageActionAdmission(); assertThrows(NullPointerException.class, () -> gate.tryAcquire(null));
        var leases = new ArrayList<StorageActionAdmission.Lease>();
        for (int i = 0; i < StorageActionAdmission.LIMIT; i++) {var lease = gate.tryAcquire(UUID.randomUUID()); assertNotNull(lease); leases.add(lease);}
        leases.forEach(StorageActionAdmission.Lease::close); assertEquals(0, gate.active());
    }
}
