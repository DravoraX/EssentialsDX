package com.dravorax.essentialsdx.storage;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Offline test helper, never included in the plugin. Run ONLY with the fixture server stopped. */
public final class FileRecoveryFixture {
    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 2) throw new IllegalArgumentException("Fixture data root and crash checkpoint required");
        Path root = Path.of(arguments[0]).toAbsolutePath().normalize();
        Path base = Path.of("C:/Users/ZenBook/.codex/tmp/edx-native-20260915").toAbsolutePath().normalize();
        if (!Set.of(base.resolve("folia/plugins/EssentialsDX"), base.resolve("paper/plugins/EssentialsDX")).contains(root))
            throw new IllegalArgumentException("Only the two disposable local fixtures are allowed");
        String selected = arguments[1];
        if (!Set.of("REPLACED_FILE:0", "COMMITTED:-1").contains(selected)) throw new IllegalArgumentException("Unknown fixture checkpoint");
        var changes = new ArrayList<FileTransactionJournal.Change>();
        for (String relative : List.of("modules/spawn/config.yml", "appearance.yml", "data/locations.yml")) {
            String before = Files.readString(root.resolve(relative), StandardCharsets.UTF_8);
            changes.add(new FileTransactionJournal.Change(relative, before,
                    before + "\n# Disposable file recovery probe: " + selected + "\n"));
        }
        var journal = new FileTransactionJournal(root, (phase, index) -> {
            if ((phase + ":" + index).equals(selected)) {
                System.out.println("TEST PROCESS HALT at " + selected + "; original/new snapshots remain in the recovery journal.");
                System.out.flush(); Runtime.getRuntime().halt(0);
            }
        });
        journal.recover(); journal.commit(changes);
        throw new AssertionError("Requested interruption was not reached");
    }
}
