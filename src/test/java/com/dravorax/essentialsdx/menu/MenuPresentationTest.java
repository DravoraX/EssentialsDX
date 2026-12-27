package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MenuPresentationTest {
    @Test void omitsInventoryOnlyClickHintsFromDialogTooltips() {
        assertFalse(MenuPresentation.readableLore("§r§bLeft click · Visit player"));
        assertFalse(MenuPresentation.readableLore("§aRight-click to manage"));
        assertFalse(MenuPresentation.readableLore(" Click to travel "));
        assertFalse(MenuPresentation.readableLore("ʟᴇғᴛ ᴄʟɪᴄᴋ ᴛᴏ ʀᴇᴠɪᴇᴡ ʀᴇᴍᴏᴠᴀʟ."));
        assertFalse(MenuPresentation.readableLore("ᴄʟɪᴄᴋ ᴛᴏ ᴅɪsᴘʟᴀʏ ᴛʜɪs ɪᴛᴇᴍ."));
        assertTrue(MenuPresentation.readableLore("Nᴇᴡ ɴᴀᴍᴇ: orchard"));
        assertTrue(MenuPresentation.readableLore("§7Searches below the bedrock roof."));
    }

    @Test void identifiesTheDefaultCloseControlInEachTypographyStyle() {
        assertTrue(MenuPresentation.isClose("Close"));
        assertTrue(MenuPresentation.isClose("ᴄʟᴏꜱᴇ"));
        assertTrue(MenuPresentation.isClose("ᴄʟᴏsᴇ Dᴇsᴋ"));
        assertFalse(MenuPresentation.isClose("Close case"));
    }
}
