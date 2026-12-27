package com.dravorax.essentialsdx.access;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.net.InetAddress;
import java.sql.DriverManager;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AccessRepositoryTest {
    @TempDir Path root;
    @Test void nameAllowlistIsCanonicalDurableAndAuditedWithoutUuidLookup() {
        Path file=root.resolve("names.sqlite");
        try(var store=new AccessRepository(file)) {
            store.allowName("NewPlayer",true,"Console").join();assertTrue(store.maintenance().names().contains("newplayer"));
            assertThrows(IllegalArgumentException.class,()->store.allowName("name with spaces",true,"Console"));
        }
        try(var store=new AccessRepository(file)) {
            assertTrue(store.maintenance().names().contains("newplayer"));store.allowName("NEWPLAYER",false,"Console").join();
            assertTrue(store.maintenance().names().isEmpty());assertEquals(2,store.auditCount().join());
        }
    }
    @Test void maintenanceAllowlistAndAuditSurviveRestart() {
        Path file = root.resolve("access.sqlite"); UUID owner = UUID.randomUUID();
        try (var store = new AccessRepository(file)) {
            store.allow(owner, true, "Console").join(); store.maintenance(true, "Database upgrade", "Console").join();
            assertTrue(store.maintenance().active()); assertTrue(store.maintenance().allowed().contains(owner)); assertEquals(2, store.auditCount().join());
        }
        try (var store = new AccessRepository(file)) {
            assertEquals("Database upgrade", store.maintenance().reason()); assertTrue(store.maintenance().allowed().contains(owner));
            store.allow(owner, false, "Console").join(); store.maintenance(false, "Upgrade complete", "Console").join();
            assertFalse(store.maintenance().active()); assertEquals(4, store.auditCount().join());
        }
    }
    @Test void banHashRevocationExpiryAndCaseSurviveRestartWithoutStoringRawIp() throws Exception {
        Path file = root.resolve("access.sqlite"); byte[] ip = InetAddress.getByName("192.0.2.17").getAddress(); UUID id;
        try (var store = new AccessRepository(file)) {
            var ban = store.ban(UUID.randomUUID(), ip, 60000, "Repeated attack attempts", "Console").join(); id = ban.id();
            assertTrue(store.banned(ip, ban.created()).isPresent()); assertTrue(store.banned(ip, ban.expires()).isEmpty());
            assertThrows(java.util.concurrent.CompletionException.class, () -> store.ban(UUID.randomUUID(), ip, 0, "Duplicate attack case", "Console").join());
            assertEquals(1, store.auditCount().join());
        }
        try (var store = new AccessRepository(file)) { store.revoke(id, "Reviewed appeal", "Console").join(); assertTrue(store.banned(ip, 0).isEmpty()); assertEquals(2, store.auditCount().join()); }
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + file); var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT digest,reason,revoked FROM access_bans")) {
            assertTrue(rows.next()); assertEquals(64, rows.getString(1).length()); assertFalse(rows.getString(1).contains("192.0.2.17"));
            assertEquals("Repeated attack attempts", rows.getString(2)); assertEquals(1, rows.getInt(3));
        }
    }
    @Test void mappedIpv6CanonicalizesAndDifferentServersHaveDifferentSecrets() {
        byte[] v4 = new byte[]{127,0,0,1}, v6 = new byte[16]; v6[10]=(byte)255; v6[11]=(byte)255; System.arraycopy(v4,0,v6,12,4);
        try (var first = new AccessRepository(root.resolve("one.sqlite")); var second = new AccessRepository(root.resolve("two.sqlite"))) {
            assertEquals(first.digest(v4), first.digest(v6)); assertNotEquals(first.digest(v4), second.digest(v4));
            assertThrows(IllegalArgumentException.class, () -> first.digest(new byte[5]));
        }
    }
    @Test void invalidInputAndDuplicateRevocationCannotMutateAudit() {
        try (var store = new AccessRepository(root.resolve("access.sqlite"))) {
            assertThrows(IllegalArgumentException.class, () -> store.maintenance(true,"bad\nreason","Console"));
            assertThrows(IllegalArgumentException.class, () -> store.ban(UUID.randomUUID(), new byte[4], -1,"bad duration","Console"));
            assertThrows(java.util.concurrent.CompletionException.class, () -> store.revoke(UUID.randomUUID(),"Appeal accepted","Console").join());
            assertEquals(0, store.auditCount().join()); assertFalse(store.maintenance().active());
        }
    }
    @Test void exclusiveProcessLockAndClosedAdmissionFailSafely() {
        Path file = root.resolve("access.sqlite"); var store = new AccessRepository(file);
        assertThrows(IllegalStateException.class, () -> new AccessRepository(file)); store.close(); store.close();
        assertThrows(java.util.concurrent.CompletionException.class, () -> store.maintenance(true,"Maintenance","Console").join());
        try (var restored = new AccessRepository(file)) { assertFalse(restored.maintenance().active()); }
    }
    @Test void missingPrimaryWithRecoverySidecarIsNotSilentlyInitialized() throws Exception {
        Path file=root.resolve("access.sqlite");
        java.nio.file.Files.writeString(Path.of(file+"-wal"), "retained recovery evidence");
        assertThrows(IllegalStateException.class, () -> new AccessRepository(file));
        assertFalse(java.nio.file.Files.exists(file));
        assertEquals("retained recovery evidence", java.nio.file.Files.readString(Path.of(file+"-wal")));
    }
}
