package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RegionalDatabasePasswordTest {
    @TempDir Path scratch;

    @Test
    void environmentTakesPrecedenceAndPreservesPassword() {
        assertEquals(" env secret ", RegionalDatabasePassword.resolve(scratch, true, " env secret "));
        assertEquals("env secret", RegionalDatabasePassword.resolve(scratch, false, "env secret"));
    }

    @Test
    void fileRequiresExplicitOptIn() throws IOException {
        Files.writeString(passwordFile(), "unused");
        var failure = assertThrows(RegionalDatabasePassword.Unavailable.class,
                () -> RegionalDatabasePassword.resolve(scratch, false, null));
        assertTrue(failure.getMessage().contains("database.password-file"));
        assertFalse(failure.getMessage().contains("unused"));
    }

    @Test
    void fileAcceptsOneUtf8LineWithOrWithoutTerminatorAndBom() throws IOException {
        Path file = passwordFile();
        String password = " p\u00e4ssword  ";
        for (String value : List.of(password, password + "\n", "\ufeff" + password + "\r\n")) {
            Files.writeString(file, value);
            assertEquals(password, RegionalDatabasePassword.resolve(scratch, true, null));
            assertEquals(password, RegionalDatabasePassword.resolve(scratch, true, "  "));
        }
    }

    @Test
    void rejectsMissingAndNonRegularFileWithoutDisclosingPath() throws IOException {
        Path file = passwordFile();
        assertFileFailure();
        Files.createDirectory(file);
        assertFileFailure();
    }

    @Test
    void rejectsInvalidContentsWithoutDisclosingThem() throws IOException {
        Path file = passwordFile();
        for (byte[] value : List.of(new byte[0], "  \n".getBytes(StandardCharsets.UTF_8),
                "test-private-value\nextra".getBytes(StandardCharsets.UTF_8),
                "test-private-value\t".getBytes(StandardCharsets.UTF_8),
                "a".repeat(4097).getBytes(StandardCharsets.UTF_8),
                new byte[]{(byte) 0xC3, (byte) 0x28})) {
            Files.write(file, value);
            var failure = assertThrows(RegionalDatabasePassword.Unavailable.class,
                    () -> RegionalDatabasePassword.resolve(scratch, true, null));
            assertTrue(failure.getMessage().contains("one non-blank UTF-8 password line"));
            assertFalse(failure.getMessage().contains("test-private-value"));
            assertNull(failure.getCause());
        }
    }

    @Test
    void rejectsSymbolicFileAndParentDirectoryWhenSupported() throws IOException {
        Path file = passwordFile();
        Path elsewhere = Files.createDirectory(scratch.resolve("elsewhere"));
        Path target = Files.writeString(elsewhere.resolve(file.getFileName()), "test-only");
        try {
            Files.createSymbolicLink(file, target);
        } catch (UnsupportedOperationException | IOException failure) {
            assumeTrue(false, "Filesystem does not permit symbolic link setup");
        }
        assertFileFailure();
        Files.delete(file);
        Files.delete(file.getParent());
        Files.createSymbolicLink(file.getParent(), elsewhere);
        assertFileFailure();
    }

    private Path passwordFile() throws IOException {
        return Files.createDirectories(scratch.resolve("modules").resolve("multiregion"))
                .resolve("database-password.txt");
    }

    private void assertFileFailure() {
        var failure = assertThrows(RegionalDatabasePassword.Unavailable.class,
                () -> RegionalDatabasePassword.resolve(scratch, true, null));
        assertTrue(failure.getMessage().contains("readable, regular file"));
        assertFalse(failure.getMessage().contains(scratch.toString()));
        assertNull(failure.getCause());
    }
}
