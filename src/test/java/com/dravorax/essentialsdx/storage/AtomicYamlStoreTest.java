package com.dravorax.essentialsdx.storage;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AtomicYamlStoreTest {
    @TempDir Path root;
    @Test void invalidMetricCannotFailAfterReplacingData() throws Exception {
        var file = root.resolve("data.yml");
        Files.writeString(file, "value: 1\n");
        assertThrows(IllegalArgumentException.class,
                () -> AtomicYamlStore.write(file, "value: 2\n", "invalid-metric"));
        assertEquals("value: 1\n", Files.readString(file));
        assertFalse(Files.exists(root.resolve("data.yml.bak")));
    }
    @Test void backupReplacementFailurePreservesBothSnapshots() throws Exception {
        var file = root.resolve("data.yml");
        var backup = root.resolve("data.yml.bak");
        AtomicYamlStore.write(file, "value: 1\n", "profiles-save");
        AtomicYamlStore.write(file, "value: 2\n", "profiles-save");
        try (var mocked = mockStatic(Files.class, CALLS_REAL_METHODS)) {
            mocked.when(() -> Files.move(any(Path.class), eq(backup),
                    eq(StandardCopyOption.REPLACE_EXISTING), eq(StandardCopyOption.ATOMIC_MOVE)))
                    .thenThrow(new AtomicMoveNotSupportedException("temporary", backup.toString(), "injected"));
            assertThrows(AtomicMoveNotSupportedException.class,
                    () -> AtomicYamlStore.write(file, "value: 3\n", "profiles-save"));
        }
        assertEquals("value: 2\n", Files.readString(file));
        assertEquals("value: 1\n", Files.readString(backup));
        try (var paths = Files.list(root)) { assertEquals(2, paths.count()); }
    }
    @Test void missingPrimaryWithBackupRequiresExplicitRecovery() throws Exception {
        var file = root.resolve("data.yml");
        var backup = root.resolve("data.yml.bak");
        Files.writeString(backup, "value: 42\n");
        assertThrows(IllegalStateException.class, () -> AtomicYamlStore.load(file));
        assertThrows(java.io.IOException.class,
                () -> AtomicYamlStore.write(file, "value: 0\n", "profiles-save"));
        assertFalse(Files.exists(file));
        assertEquals("value: 42\n", Files.readString(backup));
    }
    @Test void lastGoodBackupCanBeReadAfterReplacement() throws Exception {
        var file = root.resolve("data.yml");
        AtomicYamlStore.write(file, "balance: 1\n", "economy-save");
        AtomicYamlStore.write(file, "balance: 2\n", "economy-save");
        assertEquals(2, AtomicYamlStore.load(file).getInt("balance"));
        assertEquals(1, AtomicYamlStore.load(root.resolve("data.yml.bak")).getInt("balance"));
        try (var paths = Files.list(root)) { assertEquals(2, paths.count()); }
    }
    @Test void malformedOriginalIsNeverReplacedWithEmptyData() throws Exception {
        var file = root.resolve("data.yml"); Files.writeString(file, "accounts: [broken");
        assertThrows(IllegalStateException.class, () -> AtomicYamlStore.load(file));
        assertThrows(java.io.IOException.class, () -> AtomicYamlStore.write(file, "accounts: {}\n", "economy-save"));
        assertEquals("accounts: [broken", Files.readString(file));
    }
    @Test void malformedReplacementPreservesCurrentAndBackup() throws Exception {
        var file = root.resolve("data.yml");
        AtomicYamlStore.write(file, "value: 1\n", "profiles-save");
        AtomicYamlStore.write(file, "value: 2\n", "profiles-save");
        assertThrows(java.io.IOException.class,
                () -> AtomicYamlStore.write(file, "value: [broken", "profiles-save"));
        assertEquals("value: 2\n", Files.readString(file));
        assertEquals("value: 1\n", Files.readString(root.resolve("data.yml.bak")));
        try (var paths = Files.list(root)) { assertEquals(2, paths.count()); }
    }
    @Test void nonRegularStorageIsNotTreatedAsEmpty() throws Exception {
        var file = Files.createDirectory(root.resolve("data.yml"));
        assertThrows(IllegalStateException.class, () -> AtomicYamlStore.load(file));
        assertThrows(java.io.IOException.class,
                () -> AtomicYamlStore.write(file, "value: 1\n", "profiles-save"));
        assertTrue(Files.isDirectory(file));
    }
    @Test void unsupportedAtomicReplacementNeverFallsBackAndCleansTemporaryFile() throws Exception {
        var file = root.resolve("data.yml");
        AtomicYamlStore.write(file, "value: 1\n", "profiles-save");
        try (var mocked = mockStatic(Files.class, CALLS_REAL_METHODS)) {
            mocked.when(() -> Files.move(any(Path.class), eq(file),
                    eq(StandardCopyOption.REPLACE_EXISTING), eq(StandardCopyOption.ATOMIC_MOVE)))
                    .thenThrow(new AtomicMoveNotSupportedException("temporary", file.toString(), "injected"));
            assertThrows(AtomicMoveNotSupportedException.class,
                    () -> AtomicYamlStore.write(file, "value: 2\n", "profiles-save"));
            mocked.verify(() -> Files.move(any(Path.class), eq(file),
                    eq(StandardCopyOption.REPLACE_EXISTING)), never());
        }
        assertEquals("value: 1\n", Files.readString(file));
        assertEquals("value: 1\n", Files.readString(root.resolve("data.yml.bak")));
        try (var paths = Files.list(root)) { assertEquals(2, paths.count()); }
    }

    @Test void transientAccessDenialRetriesTheSameAtomicReplacement() throws Exception {
        var file = root.resolve("data.yml");
        AtomicYamlStore.write(file, "value: 1\n", "profiles-save");
        try (var mocked = mockStatic(Files.class, CALLS_REAL_METHODS)) {
            mocked.when(() -> Files.move(any(Path.class), eq(file),
                    eq(StandardCopyOption.REPLACE_EXISTING), eq(StandardCopyOption.ATOMIC_MOVE)))
                    .thenThrow(new AccessDeniedException(file.toString()))
                    .thenCallRealMethod();
            AtomicYamlStore.write(file, "value: 2\n", "profiles-save");
            mocked.verify(() -> Files.move(any(Path.class), eq(file),
                    eq(StandardCopyOption.REPLACE_EXISTING), eq(StandardCopyOption.ATOMIC_MOVE)), times(2));
        }
        assertEquals(2, AtomicYamlStore.load(file).getInt("value"));
        assertEquals(1, AtomicYamlStore.load(root.resolve("data.yml.bak")).getInt("value"));
        try (var paths = Files.list(root)) { assertEquals(2, paths.count()); }
    }
}
