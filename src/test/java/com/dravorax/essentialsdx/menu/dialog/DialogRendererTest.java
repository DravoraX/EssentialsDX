package com.dravorax.essentialsdx.menu.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentCaptor.forClass;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.IntStream;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextColor;
import net.md_5.bungee.api.dialog.Dialog;
import net.md_5.bungee.api.dialog.MultiActionDialog;
import net.md_5.bungee.api.dialog.action.CustomClickAction;
import net.md_5.bungee.api.dialog.action.StaticAction;
import net.md_5.bungee.api.dialog.input.TextInput;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class DialogRendererTest {
    @Test void displayOnlyTextPreservesRgbAndStripsNestedInteractions() {
        var nested = Component.text("ꜱᴜʙᴛɪᴛʟᴇ", TextColor.color(0x62F5D0))
                .clickEvent(ClickEvent.runCommand("/example"))
                .hoverEvent(HoverEvent.showText(Component.text("example-hover")))
                .insertion("example-insertion");
        var text = Component.translatable("example.title", nested).append(nested);

        String json = DialogRenderer.displayJson(text);

        assertTrue(json.contains("ꜱᴜʙᴛɪᴛʟᴇ"));
        assertTrue(json.toLowerCase(Locale.ROOT).contains("#62f5d0"), json);
        assertFalse(json.contains("/example"));
        assertFalse(json.contains("example-hover"));
        assertFalse(json.contains("example-insertion"));
    }

    @Test void neutralLabelsKeepVanillaAtlasIconsWithoutColorOrCommands() {
        var title = Component.text("Oᴠᴇʀᴡᴏʀʟᴅ", TextColor.color(0xB9F541)).decorate(net.kyori.adventure.text.format.TextDecoration.BOLD)
                .clickEvent(ClickEvent.runCommand("/example"));
        String json = DialogRenderer.neutralJson(title, DialogSprite.of(Material.GRASS_BLOCK));
        assertTrue(json.contains("minecraft:block/grass_block_side"), json);
        assertTrue(json.contains("minecraft:blocks"), json);
        assertTrue(json.contains("Oᴠᴇʀᴡᴏʀʟᴅ"), json);
        assertFalse(json.contains("color"), json);
        assertFalse(json.contains("bold"), json);
        assertFalse(json.contains("/example"), json);
        assertTrue(DialogSprite.of(Material.NETHERRACK).path().endsWith("netherrack"));
        assertTrue(DialogSprite.of(Material.END_STONE).path().endsWith("end_stone"));
    }

    @Test void singleLineDialogInputAcceptsNamesAndRejectsControlsOrOversizeValues() {
        assertTrue(DialogRenderer.validText("Cherry Sapling", 80));
        assertFalse(DialogRenderer.validText("cabin\nspawn", 32));
        assertFalse(DialogRenderer.validText("a".repeat(33), 32));
        assertFalse(DialogRenderer.validText(null, 32));
    }

    @Test void inlineGridHasOneInputActionAndOneRegistrationForTheViewer() {
        var view = catalog(1_500);
        assertEquals(4, view.columns());
        assertEquals(1_501, view.buttons().size());
        assertEquals(view.input(), view.inputFor(view.buttons().getFirst()));
        assertNull(view.inputFor(view.buttons().getLast()));
        assertNull(view.inputFor(view.exit()));

        var player = mock(Player.class);
        var newLogin = mock(Player.class);
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(newLogin.getUniqueId()).thenReturn(id);
        var received = new ArrayList<String>();
        var registry = new DialogActionRegistry();
        var stale = registry.register(player, view, (action, value) -> fail("Replaced view accepted a click"));
        var live = registry.register(player, view, (action, value) -> received.add(action + " " + value));

        registry.clicked(player, DialogActionRegistry.NAMESPACE, stale.key(0), () -> fail("Old view read input"));
        registry.clicked(newLogin, DialogActionRegistry.NAMESPACE, live.key(0), () -> fail("New login read input"));
        registry.clicked(player, DialogActionRegistry.NAMESPACE, live.key(0), () -> "a".repeat(81));
        registry.clicked(player, DialogActionRegistry.NAMESPACE, live.key(0), () -> "stone");
        registry.clicked(player, DialogActionRegistry.NAMESPACE, live.key(1), () -> fail("Consumed view read input"));
        assertEquals(List.of("search stone"), received);

        var reopened = registry.register(player, view, (action, value) -> received.add(action + " " + value));
        registry.clicked(player, DialogActionRegistry.NAMESPACE, reopened.key(1_500), () -> fail("An item button read input"));
        assertEquals(List.of("search stone", "item-1499 null"), received);
    }

    @Test void spigotOnlySearchSubmitsInlineTextAndFixedChoicesUseStaticActions() {
        var view = catalog(4);
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        var dialog = forClass(Dialog.class);
        try (var renderer = new SpigotDialogRenderer()) {
            assertTrue(renderer.showGrid(player, view, (id, value) -> fail("Display alone activated a button")));
            verify(player).showDialog(dialog.capture());
            var catalog = assertInstanceOf(MultiActionDialog.class, dialog.getValue());
            assertEquals(4, catalog.columns());
            assertInstanceOf(CustomClickAction.class, catalog.actions().getFirst().action());
            assertInstanceOf(StaticAction.class, catalog.actions().getLast().action());
            assertInstanceOf(StaticAction.class, catalog.exitAction().action());
            assertEquals(79, catalog.actions().getLast().width());
            var input = assertInstanceOf(TextInput.class, catalog.getBase().inputs().getFirst());
            assertEquals(221, input.width());
            assertFalse(input.labelVisible());
        }
    }

    private static DialogRenderer.View catalog(int items) {
        var label = Component.text("Icon catalog");
        var buttons = new ArrayList<DialogRenderer.Button>();
        buttons.add(new DialogRenderer.Button("search", label, null, null, 79, true));
        IntStream.range(0, items).forEach(index ->
                buttons.add(new DialogRenderer.Button("item-" + index, label, null, null, 79, false)));
        return new DialogRenderer.View(label, List.of(), List.of(), buttons,
                new DialogRenderer.TextInput(label, "", 80, 221, false), 4, true,
                new DialogRenderer.Button("back", label, null));
    }

    @Test void renderModelRejectsConflictingActionsAndMalformedInputs() {
        var label = Component.text("Confirm");
        var button = new DialogRenderer.Button("confirm", label, null);

        assertThrows(IllegalArgumentException.class, () -> new DialogRenderer.View(
                label, List.of(), List.of(), List.of(button, button), null));
        assertThrows(IllegalArgumentException.class, () -> new DialogRenderer.TextInput(label, "a\nb", 8));
        assertThrows(IllegalArgumentException.class, () -> new DialogRenderer.TextInput(label, "long", 3));
    }
}
