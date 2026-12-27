package com.dravorax.essentialsdx.storage;

import java.nio.file.Path;
import java.util.List;

/** Test subprocess only. The production code has no property-triggered halt/fault path. */
public final class FileTransactionCrashProbe {
    public static void main(String[] args) throws Exception {
        String selected = args[1];
        var journal = new FileTransactionJournal(Path.of(args[0]), (phase, index) -> {
            if ((phase + ":" + index).equals(selected)) Runtime.getRuntime().halt(0);
        });
        journal.recover();
        if (selected.startsWith("RECOVERED_FILE")) throw new AssertionError("Expected pending recovery");
        journal.commit(List.of(new FileTransactionJournal.Change("config.yml", "old: config\n", "new: config\n"),
                new FileTransactionJournal.Change("data/locations.yml", "old: locations\n", "new: locations\n")));
        throw new AssertionError("Crash checkpoint was not reached");
    }
}
