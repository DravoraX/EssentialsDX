package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.sql.DriverManager;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class BetaReliabilityShutdownTest {
    @Test void cleanupCanBeAttachedAfterCloseAndRunsOnlyOnce() throws Exception {
        var queue=new PlayerWriteQueue();queue.close();var calls=new java.util.concurrent.atomic.AtomicInteger();
        var cleanup=queue.closeAfterDrain(calls::incrementAndGet);cleanup.get(2,TimeUnit.SECONDS);
        assertSame(cleanup,queue.closeAfterDrain(()->{throw new AssertionError("Duplicate cleanup");}));
        assertEquals(1,calls.get());assertTrue(queue.submit(UUID.randomUUID(),()->1).isCompletedExceptionally());
    }
    @Test void acceptedWritesSettleBeforeCleanupEvenWhenCallerIsInterrupted() throws Exception {
        var queue=new PlayerWriteQueue();var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        var work=queue.submit(UUID.randomUUID(),()->{entered.countDown();try{release.await();}catch(InterruptedException e){throw new IllegalStateException(e);}return 7;});
        try {
            assertTrue(entered.await(2,TimeUnit.SECONDS));var cleanup=queue.closeAfterDrain(calls::incrementAndGet);
            Thread.currentThread().interrupt();assertThrows(IllegalStateException.class,queue::close);
            assertTrue(Thread.interrupted());assertEquals(0,calls.get());release.countDown();
            assertEquals(7,work.get(2,TimeUnit.SECONDS));cleanup.get(2,TimeUnit.SECONDS);assertEquals(1,calls.get());
        } finally {Thread.interrupted();release.countDown();queue.close();}
    }
    @Test void timedOutRegionalDisableMustEventuallyClosePoolAfterWritesActuallyDrain() throws Exception {
        var plugin=mock(RegionalEssentialsDxPlugin.class,CALLS_REAL_METHODS);doReturn(Logger.getAnonymousLogger()).when(plugin).getLogger();
        var ledger=mock(RegionalLedger.class);var writes=new PlayerWriteQueue();
        field(plugin,"providers",new ArrayList<>());field(plugin,"ledger",ledger);field(plugin,"writes",writes);
        field(plugin,"onlineSessions",new ConcurrentHashMap<>());
        field(plugin,"suspendedSessions",new ConcurrentHashMap<>());
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        var task=writes.submit(UUID.randomUUID(),()->{entered.countDown();try{release.await();}catch(InterruptedException e){Thread.currentThread().interrupt();}return null;});
        assertTrue(entered.await(2,TimeUnit.SECONDS));
        // Do not deregister the test JVM's drivers when executing a mocked plugin entry point.
        Thread shutdown=Thread.startVirtualThread(()->{try(var manager=mockStatic(DriverManager.class)){manager.when(DriverManager::drivers).thenReturn(Stream.empty());plugin.onDisable();}});
        try {
            shutdown.join(15000);assertFalse(shutdown.isAlive(),"expected the real ten-second drain deadline");
            release.countDown();task.get(2,TimeUnit.SECONDS);writes.close();Thread.sleep(200);
            verify(ledger,times(1)).close();
        } finally {release.countDown();shutdown.join(15000);writes.close();}
    }
    private static void field(Object object,String name,Object value)throws Exception {
        var f=RegionalEssentialsDxPlugin.class.getDeclaredField(name);f.setAccessible(true);f.set(object,value);
    }
}
