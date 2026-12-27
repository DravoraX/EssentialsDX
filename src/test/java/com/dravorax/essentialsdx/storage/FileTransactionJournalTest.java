package com.dravorax.essentialsdx.storage;

import static org.junit.jupiter.api.Assertions.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileTransactionJournalTest {
    @TempDir Path root;
    private List<FileTransactionJournal.Change> edits() throws Exception {
        Files.writeString(root.resolve("one.yml"), "value: old-one\n");
        Files.writeString(root.resolve("two.yml"), "value: old-two\n");
        return List.of(new FileTransactionJournal.Change("one.yml", "value: old-one\n", "value: new-one\n"),
                new FileTransactionJournal.Change("two.yml", "value: old-two\n", "value: new-two\n"));
    }
    private FileTransactionJournal brokenAt(String phase, int index) throws Exception {
        var journal = new FileTransactionJournal(root, (point, position) -> {
            if (point.equals(phase) && position == index) throw new IOException("Injected storage interruption");
        });
        journal.recover(); return journal;
    }
    @Test void wholeGroupCommitsAndDoesNotReplayOnNextStartup() throws Exception {
        var changes = edits(); var journal = new FileTransactionJournal(root); journal.recover(); journal.commit(changes);
        assertEquals("value: new-one\n", Files.readString(root.resolve("one.yml")));
        assertEquals("value: new-two\n", Files.readString(root.resolve("two.yml")));
        assertEquals("NONE", new FileTransactionJournal(root).recover().outcome());
        Files.writeString(root.resolve("one.yml"), "owner: changed later\n");
        assertEquals("NONE", new FileTransactionJournal(root).recover().outcome());
    }
    @Test void partialGroupRollsBackBeforeReuseAndWriteFailurePausesRuntime() throws Exception {
        var changes = edits(); var journal = brokenAt("REPLACED_FILE", 0);
        assertThrows(FileTransactionJournal.RecoveryRequiredException.class, () -> journal.commit(changes));
        assertEquals("value: new-one\n", Files.readString(root.resolve("one.yml")));
        assertThrows(IOException.class, journal::requireReady);
        assertThrows(IOException.class, () -> journal.commit(List.of()));
        assertThrows(IOException.class, journal::recover); // Recovery is startup-only, not live replay.
        var next = new FileTransactionJournal(root);
        assertEquals("ROLLED_BACK", next.recover().outcome());
        assertEquals("value: old-one\n", Files.readString(root.resolve("one.yml")));
        assertEquals("value: old-two\n", Files.readString(root.resolve("two.yml")));
        next.commit(changes);
    }
    @Test void committedDecisionIsCompletedNotRolledBackAfterLostAcknowledgement() throws Exception {
        var changes = edits();
        assertThrows(IOException.class, () -> brokenAt("COMMITTED", -1).commit(changes));
        var result = new FileTransactionJournal(root).recover();
        assertEquals("COMPLETED", result.outcome()); assertEquals(2, result.files());
        assertEquals("value: new-one\n", Files.readString(root.resolve("one.yml")));
        assertEquals("value: new-two\n", Files.readString(root.resolve("two.yml")));
    }
    @Test void unreviewedDiskChangeIsRejectedBeforePreparingAnything() throws Exception {
        var changes = edits(); var journal = new FileTransactionJournal(root); journal.recover();
        Files.writeString(root.resolve("two.yml"), "owner: private-edit\n");
        IOException failure = assertThrows(IOException.class, () -> journal.commit(changes));
        assertTrue(failure.getMessage().contains("two.yml")); assertFalse(failure.getMessage().contains("private-edit"));
        assertEquals("value: old-one\n", Files.readString(root.resolve("one.yml")));
        journal.requireReady(); assertEquals("NONE", new FileTransactionJournal(root).recover().outcome());
    }
    @Test void unexpectedOwnerEditBlocksWholeRecoveryWithoutOverwritingOtherFiles() throws Exception {
        var changes = edits(); assertThrows(IOException.class, () -> brokenAt("REPLACED_FILE", 0).commit(changes));
        Files.writeString(root.resolve("two.yml"), "owner: keep me\n");
        assertThrows(IOException.class, () -> new FileTransactionJournal(root).recover());
        assertEquals("value: new-one\n", Files.readString(root.resolve("one.yml")));
        assertEquals("owner: keep me\n", Files.readString(root.resolve("two.yml")));
    }
    @Test void interruptedRecoveryIsItselfIdempotent() throws Exception {
        var changes = edits(); assertThrows(IOException.class, () -> brokenAt("REPLACED_FILE", 1).commit(changes));
        var interrupted = new FileTransactionJournal(root, (phase, index) -> {
            if (phase.equals("RECOVERED_FILE") && index == 0) throw new IOException("Interrupted recovery");
        });
        assertThrows(IOException.class, interrupted::recover);
        assertEquals("ROLLED_BACK", new FileTransactionJournal(root).recover().outcome());
        assertEquals("value: old-one\n", Files.readString(root.resolve("one.yml")));
        assertEquals("value: old-two\n", Files.readString(root.resolve("two.yml")));
    }
    @Test void newlyCreatedLocationIsRemovedWhenUncommittedSetupRollsBack() throws Exception {
        var changes = List.of(new FileTransactionJournal.Change("data/locations.yml", null, "schema-version: 1\n"));
        assertThrows(IOException.class, () -> brokenAt("REPLACED_FILE", 0).commit(changes));
        assertTrue(Files.isRegularFile(root.resolve("data/locations.yml")));
        new FileTransactionJournal(root).recover(); assertFalse(Files.exists(root.resolve("data/locations.yml")));
    }
    @Test void corruptJournalPayloadCannotOverwriteAnyTarget() throws Exception {
        var changes = edits(); assertThrows(IOException.class, () -> brokenAt("REPLACED_FILE", 0).commit(changes));
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + root.resolve(FileTransactionJournal.JOURNAL)); var sql = db.createStatement()) {
            sql.executeUpdate("UPDATE edx_file_entries SET previous=x'00' WHERE position=0");
        }
        assertThrows(IOException.class, () -> new FileTransactionJournal(root).recover());
        assertEquals("value: new-one\n", Files.readString(root.resolve("one.yml")));
    }
    @Test void traversalAndInternalTargetsAreRejected() throws Exception {
        var journal = new FileTransactionJournal(root); journal.recover();
        for (String name : List.of("../outside.yml", "/absolute.yml", "data/../config.yml", "recovery/private.yml", "RECOVERY/private.yml",
                "backups/old.yml", "C:/outside.yml", "data/CON.yml", "data/file.yml.", "data//file.yml", "data/./file.yml"))
            assertThrows(IOException.class, () -> journal.commit(List.of(new FileTransactionJournal.Change(name, null, "x: 1\n"))), name);
        journal.requireReady();
    }
    @Test void directoryTargetsAreNeverReplaced() throws Exception {
        Files.createDirectory(root.resolve("directory.yml")); var journal = new FileTransactionJournal(root); journal.recover();
        assertThrows(IOException.class, () -> journal.commit(List.of(new FileTransactionJournal.Change("directory.yml", null, "x: 1\n"))));
        assertTrue(Files.isDirectory(root.resolve("directory.yml")));
    }
    @Test void customYamlExtensionAndUnicodeFolderArePreserved() throws Exception {
        var journal = new FileTransactionJournal(root); journal.recover();
        journal.commit(List.of(new FileTransactionJournal.Change("données/location data.yaml", null, "schema-version: 1\n")));
        assertEquals("schema-version: 1\n", Files.readString(root.resolve("données/location data.yaml")));
    }
    @Test void orphanedSnapshotsRefuseStartupRatherThanBeingSilentlyDiscarded() throws Exception {
        var changes = edits(); assertThrows(IOException.class, () -> brokenAt("PREPARED", -1).commit(changes));
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + root.resolve(FileTransactionJournal.JOURNAL)); var sql = db.createStatement()) {
            sql.executeUpdate("DELETE FROM edx_file_transaction");
        }
        assertThrows(IOException.class, () -> new FileTransactionJournal(root).recover());
        assertEquals("value: old-one\n", Files.readString(root.resolve("one.yml")));
    }
}
