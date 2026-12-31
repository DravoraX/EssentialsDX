package com.dravorax.essentialsdx.inventory;

import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletionException;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import static com.dravorax.essentialsdx.inventory.SnapshotStore.*;
import static org.junit.jupiter.api.Assertions.*;

class SnapshotStoreTest {
    @TempDir Path temp;
    final UUID player = UUID.randomUUID();
    final long now = System.currentTimeMillis();
    private Entry row(UUID id, int sequence, Reason reason) {
        return new Entry(UUID.randomUUID(),id,"StaffTest",now + sequence,reason,"eu","world",13,3,"Mod");
    }

    @Test void persistsByUuidAcrossRestartAndRefusesReusedNames() {
        var db = sqlite(temp.resolve("test.sqlite"));
        Entry initial = row(player,1,Reason.MANUAL);
        try (var save = new SnapshotStore(db)) {
            save.save(initial,new byte[]{1,2},5,14).join();
            assertEquals(initial,save.history(null,"stafftest").join().entries().getFirst());
        }
        try (var read = new SnapshotStore(db)) {
            assertArrayEquals(new byte[]{1,2},read.load(initial).join());
            var other = row(UUID.randomUUID(),2,Reason.QUIT);
            read.save(other,new byte[]{3},5,14).join();
            assertTrue(read.history(null,"STAFFTEST").join().ambiguous());
            assertEquals(List.of(initial),read.history(player,"").join().entries());
            assertNull(read.load(new Entry(initial.id(),other.owner(),"",0,Reason.JOIN,"","",0,0,"")).join());
        }
    }

    @Test void duplicateSkipsExcludeDeathAndSafetyAndPruningIsPerPlayer() {
        try (var store = new SnapshotStore(sqlite(temp.resolve("history.sqlite")))) {
            Entry first = row(player,0,Reason.JOIN);
            var other = row(UUID.randomUUID(),1,Reason.QUIT);
            byte[] data = {1,2,3};
            assertTrue(store.save(first,data,2,14).join());
            assertTrue(store.save(other,data,2,14).join());
            assertFalse(store.save(row(player,2,Reason.PERIODIC),data,2,14).join());
            assertFalse(store.save(row(player,3,Reason.ENDER_CHEST),data,2,14).join());
            assertTrue(store.save(row(player,4,Reason.DEATH),data,2,14).join());
            assertTrue(store.save(row(player,5,Reason.BEFORE_RESTORE),data,2,14).join());
            assertNull(store.load(first).join());
            assertArrayEquals(data,store.load(other).join());
            assertEquals(List.of(Reason.BEFORE_RESTORE,Reason.DEATH),
                    store.history(player,"").join().entries().stream().map(Entry::reason).toList());
        }
    }

    @Test void failedInsertRollsBackAndLeavesTheOldRecordReadable() {
        try (var store = new SnapshotStore(sqlite(temp.resolve("history.sqlite")))) {
            Entry r = row(player,3,Reason.MANUAL);
            store.save(r,new byte[]{42},5,14).join();
            assertThrows(CompletionException.class, () -> store.save(r,new byte[]{43},5,14).join());
            assertArrayEquals(new byte[]{42},store.load(r).join());
        }
    }

    @Test void malformedTruncatedOrOversizedPayloadNeverDecodes() {
        var empty = new SnapshotCodec(new ItemStack[41],new ItemStack[27]);
        byte[] encoded = empty.encode();
        assertEquals(41,SnapshotCodec.decode(encoded).inventory().length);
        assertEquals(27,SnapshotCodec.decode(encoded).chest().length);
        assertThrows(IllegalArgumentException.class,() -> SnapshotCodec.decode(Arrays.copyOf(encoded,encoded.length-1)));
        encoded[22] ^= 1;
        assertThrows(IllegalArgumentException.class,() -> SnapshotCodec.decode(encoded));
        assertThrows(IllegalArgumentException.class,() -> SnapshotCodec.decode(new byte[SnapshotCodec.MAX_BYTES+1]));
        assertThrows(IllegalArgumentException.class,() -> new SnapshotCodec(new ItemStack[40],new ItemStack[27]));
    }

    @Test
    @EnabledIfEnvironmentVariable(named="EDX_INVENTORY_TEST_URL", matches="jdbc:postgresql://127[.]0[.]0[.]1:55486/edx_inventory_test.*")
    void twoWorkersShareSnapshotHistoryAndPersistPayloadsInPostgres() {
        Database db = new Database() {
            @Override public <T> T transaction(Sql<T> work) {
                try (var c = DriverManager.getConnection(System.getenv("EDX_INVENTORY_TEST_URL"))) {
                    c.setAutoCommit(false);
                    T result = work.run(c); c.commit(); return result;
                } catch (SQLException e) { throw new IllegalStateException(e); }
            }
        };
        try (var eu = new SnapshotStore(db); var za = new SnapshotStore(db)) {
            Entry source = row(player,1,Reason.DEATH);
            byte[] bytes = {1,0,5,-128};
            assertTrue(eu.save(source,bytes,60,14).join());
            assertEquals(source,za.history(player,"").join().entries().getFirst());
            assertArrayEquals(bytes,za.load(source).join());
            assertFalse(za.save(row(player,2,Reason.PERIODIC),bytes,60,14).join());
        }
    }
}
