package com.dravorax.essentialsdx.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

class SmallCapsTest {
    @Test
    void stylesProseWithoutChangingTagsOrPlaceholderNames() {
        assertEquals("<red>ᴀᴄᴄᴇss ʟᴏᴄᴋᴇᴅ</red> <player>",
                SmallCaps.template("<red>Access locked</red> <player>"));
    }

    @Test
    void preservesClickActionsAndQuotedGreaterThanCharacters() {
        final String input = "<click:run_command:'/warp Lobby'><hover:show_text:'Go > Lobby'>Open</hover></click>";
        assertEquals("<click:run_command:'/warp Lobby'><hover:show_text:'Go > Lobby'>ᴏᴘᴇɴ</hover></click>",
                SmallCaps.template(input));
    }

    @Test
    void preservesCopyableCommandsAndLiteralArguments() {
        assertEquals("ᴜsᴇ /eco give Alice 50\nʀᴇᴀᴅʏ", SmallCaps.template("Use /eco give Alice 50\nReady"));
    }

    @Test
    void preservesPathsUrlsPermissionNodesAndEmails() {
        final String input = "modules/rtp/worlds.yml https://example.org/Foo essentialsdx.command.anvil staff@example.org";
        assertEquals(input, SmallCaps.template(input));
    }

    @Test
    void leavesUnicodeAndNumbersIntactAndHandlesMalformedTags() {
        assertEquals("ɴᴀᴍᴇ 42 中文", SmallCaps.text("Name 42 中文"));
        assertEquals("<ʙʀᴏᴋᴇɴ ᴛᴀɢ", SmallCaps.template("<broken tag"));
        assertTrue(SmallCaps.template("<".repeat(10000)).length() == 10000);
    }
}
