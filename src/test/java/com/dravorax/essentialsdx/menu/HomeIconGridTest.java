package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dravorax.essentialsdx.menu.dialog.DialogRenderer;
import com.dravorax.essentialsdx.messaging.MessageService;
import java.util.Collections;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class HomeIconGridTest {
    @Test
    void allItemsAreInOneScrollableViewAndOnlyFindReadsSearchInput() {
        var config = new YamlConfiguration();
        var view = HomeIconGrid.view(messages(), config, "", Collections.nCopies(1_504, Material.ACACIA_BOAT));

        assertEquals(4, view.columns());
        assertEquals(1_508, view.buttons().size());
        assertEquals(List.of("find", "show-all", "default", "back"),
                view.buttons().subList(0, 4).stream().map(DialogRenderer.Button::id).toList());
        assertEquals(List.of("find"), view.buttons().stream().filter(DialogRenderer.Button::readsInput)
                .map(DialogRenderer.Button::id).toList());
        assertEquals("", view.input().initial());
        assertTrue(view.input().labelVisible());
        assertEquals("minecraft:item/acacia_boat", view.buttons().getLast().sprite().path());
        assertEquals("close", view.exit().id());
    }

    @Test
    void noMatchesKeepsControlsAndSubmittedPrefixWithOwnerDimensions() {
        var config = new YamlConfiguration();
        config.set("home-icons.dialog-grid.columns", 2);
        config.set("home-icons.dialog-grid.button-width", 145);
        config.set("home-icons.dialog-grid.input-width", 220);
        var view = HomeIconGrid.view(messages(), config, "No-match", List.of());

        assertEquals("No-match", view.input().initial());
        assertEquals(2, view.columns());
        assertEquals(145, view.buttons().getFirst().width());
        assertEquals(220, view.input().width());
        assertEquals(4, view.buttons().size());
        assertFalse(view.lines().isEmpty());
    }

    private static MessageService messages() {
        var messages = mock(MessageService.class);
        when(messages.menuLegacy(anyString(), anyMap())).thenAnswer(call -> call.getArgument(0));
        return messages;
    }
}
