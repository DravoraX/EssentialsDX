package com.dravorax.essentialsdx.signs;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class SignActionTest {
    @Test void allowlistCannotExecuteArbitraryCommandsOrKitManagement() {
        for (String type : Set.of("console", "command", "op", "sudo", "eco", "minecraft:give")) {
            assertTrue(SignAction.fromInput(type, "Alice").isEmpty(), type);
        }
        for (String target : Set.of("edit", "SAVE", "claim", "upgrade", "starter op Alice", "starter\nhelp",
                "starter;op", "../starter", "<click:run_command:'/op Alice'>", "x".repeat(25))) {
            assertTrue(SignAction.fromInput("kit", target).isEmpty(), target);
        }
        assertTrue(SignAction.fromInput("spawn", "Alice").isEmpty());
        assertTrue(SignAction.fromInput("warp", "").isEmpty());
    }

    @Test void persistentMarkersRoundTripAndKeepOnlyTheExpectedArguments() {
        final SignAction kit = SignAction.fromInput(" KiT ", " Starter-V2 ").orElseThrow();
        assertEquals("1|kit|starter-v2", kit.marker());
        assertEquals(kit, SignAction.fromMarker(kit.marker()).orElseThrow());
        assertArrayEquals(new String[] {"starter-v2"}, kit.arguments());
        assertEquals("essentialsdx.signs.use.kit", kit.permission("use"));
        assertEquals("essentialsdx.command.kit", kit.type().commandPermission());
        assertEquals("kit", kit.type().command());
        for (SignAction.Type type : new SignAction.Type[] {SignAction.Type.SPAWN,
                SignAction.Type.WORKBENCH, SignAction.Type.BALANCE}) {
            final SignAction action = new SignAction(type, "");
            assertEquals(action, SignAction.fromMarker(action.marker()).orElseThrow());
            assertEquals(0, action.arguments().length);
        }
    }

    @Test void malformedOrFutureMarkersFailClosed() {
        for (String marker : Set.of("2|kit|starter", "1|kit|starter|op", "1|balance|Alice",
                "1|console|stop", "1|kit|edit", "kit|starter", "x".repeat(1024))) {
            assertTrue(SignAction.fromMarker(marker).isEmpty(), marker);
        }
        assertTrue(SignAction.fromMarker(null).isEmpty());
        assertTrue(SignAction.fromInput(null, "starter").isEmpty());
    }
}
