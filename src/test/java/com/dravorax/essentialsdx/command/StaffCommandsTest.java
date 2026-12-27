package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

final class StaffCommandsTest {
    @Test void sudoCannotBorrowTargetPermissionsForAnUnreviewedCommand() {
        var allowed = java.util.List.of("essentialsdx:ping", "minecraft:restart");
        assertNull(StaffCommands.allowedSudoCommand("essentialsdx:eco give Attacker 1000", Set.of(), allowed));
        assertNull(StaffCommands.allowedSudoCommand("otherplugin:ping", Set.of(), allowed));
        assertNull(StaffCommands.allowedSudoCommand("minecraft:restart", Set.of(), allowed));
        assertNull(StaffCommands.allowedSudoCommand("ping\nrestart", Set.of(), allowed));
        assertEquals("essentialsdx:ping", StaffCommands.allowedSudoCommand("ping", Set.of(), allowed));
        assertNull(StaffCommands.allowedSudoCommand("ping", Set.of("essentialsdx:ping"), allowed));
        assertNull(StaffCommands.allowedSudoCommand("ping", Set.of(), java.util.List.of()));
    }
    @Test
    void mandatoryBlocksCannotBeBypassedWithANamespace() {
        assertTrue(StaffCommands.isSudoBlocked("minecraft:op Someone", Set.of()));
        assertTrue(StaffCommands.isSudoBlocked("bukkit:reload", Set.of()));
        assertTrue(StaffCommands.isSudoBlocked("essentialsdx:sudo Someone say hi", Set.of()));
        assertTrue(StaffCommands.isSudoBlocked("minecraft:execute as @a run stop", Set.of()));
    }

    @Test
    void configuredBlocksAndLengthCapAreApplied() {
        assertTrue(StaffCommands.isSudoBlocked("/luckperms user Someone parent add owner", Set.of("luckperms")));
        assertTrue(StaffCommands.isSudoBlocked("say " + "x".repeat(509), Set.of()));
        assertFalse(StaffCommands.isSudoBlocked("say hello", Set.of()));
    }
}
