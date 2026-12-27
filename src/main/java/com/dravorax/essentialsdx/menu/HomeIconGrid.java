package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.home.HomeIcons;
import com.dravorax.essentialsdx.menu.dialog.DialogRenderer;
import com.dravorax.essentialsdx.menu.dialog.DialogSprite;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.messaging.SmallCaps;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;

/** The Homes icon catalog uses Minecraft's scrollable multi-action dialog. */
public final class HomeIconGrid {
    private static final String PATH = "home-icons.dialog-grid.";
    private static final int MAX_ITEMS = 2_043;
    private static final String DEFAULT_LABEL = "<body><item></body>";
    private static final Map<Material, Tile> TILES = new ConcurrentHashMap<>();
    private record Tile(Component label, DialogSprite sprite) { }

    private HomeIconGrid() { }

    public static boolean open(MessageService messages, Player player, Inventory logical,
                               ConfigurationSection config, String query, Consumer<String> search,
                               Consumer<Material> select, Runnable back) {
        List<Material> materials = HomeIcons.matching(config, query);
        if (materials.size() > MAX_ITEMS) return false;
        var grid = view(messages, config, query, materials);
        return MenuPresentation.openGrid(messages, player, logical, grid, (id, value) -> {
            switch (id) {
                case "find" -> search.accept(value);
                case "show-all" -> search.accept("");
                case "default" -> select.accept(null);
                case "back" -> back.run();
                default -> {
                    if (id.startsWith("item-")) {
                        // Only IDs issued by the active dialog reach this handler.
                        int index = Integer.parseInt(id.substring(5));
                        if (index >= 0 && index < materials.size()) select.accept(materials.get(index));
                    }
                }
            }
        });
    }

    static DialogRenderer.View view(MessageService messages, ConfigurationSection config, String query,
                                    List<Material> materials) {
        int columns = Math.clamp(config.getInt(PATH + "columns", 4), 1, 4);
        int width = Math.clamp(config.getInt(PATH + "button-width", 92), 64, 220);
        var buttons = new ArrayList<DialogRenderer.Button>(4 + materials.size());
        buttons.add(control(messages, config, "find", "Find Items", Material.SPYGLASS, width, true));
        buttons.add(control(messages, config, "show-all", "Show All", Material.BOOK, width, false));
        buttons.add(control(messages, config, "default", "Default Icon", Material.LIGHT_GRAY_DYE, width, false));
        buttons.add(control(messages, config, "back", "Back to Home", Material.ARROW, width, false));

        String template = config.getString("icon-choice-name", DEFAULT_LABEL);
        Component choiceHint = text(messages, config.getString(PATH + "item-hover", "<aqua>Usᴇ ғᴏʀ ᴛʜɪs ʜᴏᴍᴇ.</aqua>"));
        for (int index = 0; index < materials.size(); index++) {
            Material material = materials.get(index);
            Tile tile = TILES.computeIfAbsent(material, item ->
                    new Tile(Component.text(SmallCaps.text(HomeIcons.label(item))), DialogSprite.of(item)));
            Component label = DEFAULT_LABEL.equals(template) ? tile.label()
                    : legacy(messages.menuLegacy(template, Map.of("item", SmallCaps.text(HomeIcons.label(material)))));
            var tooltip = tile.label().append(Component.newline()).append(choiceHint);
            buttons.add(new DialogRenderer.Button("item-" + index, label, tooltip, tile.sprite(), width, false));
        }

        String initial = query == null ? "" : query.strip();
        if (initial.length() > HomeIcons.MAX_QUERY_LENGTH || initial.codePoints().anyMatch(Character::isISOControl)) initial = "";
        var input = new DialogRenderer.TextInput(text(messages, config.getString(PATH + "field", SmallCaps.text("Item name starts with"))),
                initial, HomeIcons.MAX_QUERY_LENGTH, Math.clamp(config.getInt(PATH + "input-width", 250), 128, 360), true);
        var lines = materials.isEmpty() ? List.of(new DialogRenderer.Line(text(messages,
                config.getString(PATH + "no-results", "No matches. Try a shorter name or choose Show All.")), null))
                : List.<DialogRenderer.Line>of();
        var close = new DialogRenderer.Button("close", text(messages, config.getString("close-name", "Close")), null);
        return new DialogRenderer.View(Component.empty(), lines, List.of(), buttons, input, columns, true, close);
    }

    private static DialogRenderer.Button control(MessageService messages, ConfigurationSection config, String id,
                                                 String label, Material material, int width, boolean readsInput) {
        String hint = config.getString(PATH + id + ".hover");
        return new DialogRenderer.Button(id, text(messages, config.getString(PATH + id + ".label", SmallCaps.text(label))),
                hint == null || hint.isBlank() ? null : text(messages, hint), DialogSprite.of(material), width, readsInput);
    }

    private static Component text(MessageService messages, String template) {
        return legacy(messages.menuLegacy(template, Map.of()));
    }

    private static Component legacy(String value) {
        return LegacyComponentSerializer.legacySection().deserialize(value);
    }
}
