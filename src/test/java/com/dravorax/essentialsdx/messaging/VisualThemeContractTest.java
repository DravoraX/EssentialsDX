package com.dravorax.essentialsdx.messaging;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;
import net.kyori.adventure.platform.bukkit.BukkitAudiences;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;

/** Presentation contracts, NOT a substitute for rendered Minecraft-client review. */
class VisualThemeContractTest {
    static final Path RESOURCES = Path.of("src/main/resources");
    static final Pattern STYLE = Pattern.compile("</?(?:title|body|heading|muted|aqua|sky|lime|action|warning|orange|red|green|gradient)(?::[^>]*)?>");

    @Test void everyBundledVisualTemplateRendersWithoutLeakingColourTags() throws Exception {
        var appearance = yaml("appearance.yml"); var configs = mock(ConfigurationManager.class);
        when(configs.file(anyString())).thenReturn(appearance); var plugin = mock(JavaPlugin.class);
        Set<String> styles = Set.of("title", "body", "heading", "muted", "aqua", "sky", "lime", "action", "warning", "orange", "red", "green",
                "gray", "dark_gray", "white", "yellow", "gold", "dark_red", "bold", "italic", "underlined", "strikethrough", "reset", "newline", "br", "positive", "negative", "accent", "secondary");
        int templates = 0;
        try (var factory = mockStatic(BukkitAudiences.class)) {
            factory.when(() -> BukkitAudiences.create(plugin)).thenReturn(mock(BukkitAudiences.class));
            try (var messages = new MessageService(plugin, configs); var paths = Files.walk(RESOURCES)) {
                for (Path file : paths.filter(p -> p.toString().endsWith(".yml")).toList()) {
                    var config = new YamlConfiguration(); config.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
                    for (String key : config.getKeys(true)) {
                        Object value = config.get(key);
                        var lines = value instanceof String s ? List.of(s) : value instanceof List<?> list ? list : List.of();
                        for (Object entry : lines) if (entry instanceof String text && STYLE.matcher(text).find()) {
                            var values = new HashMap<String, Object>(); var matcher = Pattern.compile("<([a-zA-Z_][a-zA-Z_0-9-]*)>").matcher(text);
                            while (matcher.find()) if (!styles.contains(matcher.group(1))) values.put(matcher.group(1), "Sample");
                            String plain = plain(messages.parse(text, values));
                            assertFalse(STYLE.matcher(plain).find(), () -> file + ":" + key + " leaked markup: " + plain);
                            templates++;
                        }
                    }
                }
            }
        }
        assertTrue(templates > 500, "Keep this check broad enough to cover messages and all menu families");
    }

    @Test void semanticPaletteHasReadableContrastOnItsActualNativeBackgrounds() throws Exception {
        var palette = yaml("appearance.yml");
        assertTrue(contrast(palette.getString("palette.title"), "#C6C6C6") >= 4.5, "Title lives on a light native frame");
        for (String role : List.of("heading", "aqua", "body", "action", "muted", "red", "orange", "lime"))
            assertTrue(contrast(palette.getString("palette." + role), "#100010") >= 4.5, role);
        assertEquals("#B9F541", palette.getString("palette.lime"));
        assertEquals("#67E8F9", palette.getString("palette.aqua"));
        assertTrue(palette.getBoolean("typography.small-caps"));
    }

    @Test void everyMenuUsesDarkTitlesAndIntentionalWhitespaceByDefault() throws Exception {
        int menus = 0;
        try (var files = Files.walk(RESOURCES.resolve("modules"))) {
            for (Path path : files.filter(p -> p.toString().endsWith("menu.yml") || p.toString().endsWith("editor.yml") || p.toString().endsWith("setup.yml")).toList()) {
                var menu = new YamlConfiguration(); menu.loadFromString(Files.readString(path));
                for (String key : menu.getKeys(true)) if (key.contains("title") && menu.isString(key))
                    assertTrue(menu.getString(key).contains("<title>"), path + ":" + key);
                if (!path.toString().endsWith("editor.yml"))
                    assertFalse(menu.getBoolean("fill-unused-slots", menu.getBoolean("filler-enabled", false)), path.toString());
                menus++;
            }
        }
        assertEquals(20, menus, "Includes leaderboards, stats, owner reload confirmation and the regional travel menu");
        var stations = yaml("modules/workstations/config.yml");
        for (String station : stations.getConfigurationSection("stations").getKeys(false))
            assertTrue(stations.getString("stations." + station + ".title").contains("<title>"), station);
    }

    private static YamlConfiguration yaml(String name) throws Exception {
        var result = new YamlConfiguration(); result.loadFromString(Files.readString(RESOURCES.resolve(name))); return result;
    }
    static String plain(Component component) {
        StringBuilder result = new StringBuilder(component instanceof TextComponent text ? text.content() : "");
        component.children().forEach(child -> result.append(plain(child))); return result.toString();
    }
    static double contrast(String a, String b) { double x = luminance(a), y = luminance(b); return (Math.max(x, y) + .05) / (Math.min(x, y) + .05); }
    static double luminance(String color) {
        int rgb = Integer.parseInt(color.substring(1), 16); double[] values = new double[3];
        for (int i = 0; i < 3; i++) { double c = ((rgb >> (16 - i * 8)) & 255) / 255.0; values[i] = c <= .04045 ? c / 12.92 : Math.pow((c + .055) / 1.055, 2.4); }
        return .2126 * values[0] + .7152 * values[1] + .0722 * values[2];
    }
}
