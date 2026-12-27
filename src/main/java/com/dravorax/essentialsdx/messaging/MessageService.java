package com.dravorax.essentialsdx.messaging;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import net.kyori.adventure.platform.bukkit.BukkitAudiences;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class MessageService implements AutoCloseable {
    private static final Pattern SAFE_TAG = Pattern.compile("[a-z0-9_]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern ARGUMENT_TAG = Pattern.compile("<([a-zA-Z0-9_]+)>");
    private final ConfigurationManager configurations;
    private final BukkitAudiences audiences;
    private com.dravorax.essentialsdx.menu.MenuPresentation menuPresentation;
    private volatile com.dravorax.essentialsdx.settings.PlayerPreferences preferences;

    public void preferences(com.dravorax.essentialsdx.settings.PlayerPreferences settings) {
        preferences = settings;
    }

    public com.dravorax.essentialsdx.settings.PlayerPreferences preferences() {
        return preferences;
    }
    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private volatile org.bukkit.configuration.file.YamlConfiguration paletteSource;
    private volatile TagResolver brandTags = TagResolver.empty();
    private final LegacyComponentSerializer legacy = LegacyComponentSerializer.builder()
            .character('§')
            .hexColors()
            .useUnusualXRepeatedCharacterHexFormat()
            .build();

    public MessageService(final JavaPlugin plugin, final ConfigurationManager configurations) {
        this.configurations = Objects.requireNonNull(configurations, "configurations");
        this.audiences = BukkitAudiences.create(Objects.requireNonNull(plugin, "plugin"));
    }

    public void send(final CommandSender sender, final String key) {
        send(sender, key, Map.of());
    }

    public void send(final CommandSender sender, final String key, final Map<String, ?> values) {
        final String body = configurations.file("messages.yml").getString(key);
        if (body == null) {
            audiences.sender(sender).sendMessage(Component.text("Missing message: " + key));
            return;
        }
        final String prefix = configurations.file("messages.yml").getString("prefix", "");
        if (body.isEmpty()) return;
        audiences.sender(sender).sendMessage(parse(prefix + body, values, smallCapsFor(sender)));
    }

    public void sendUnprefixed(final CommandSender sender, final String key) {
        sendUnprefixed(sender, key, Map.of());
    }

    public void sendUnprefixed(final CommandSender sender, final String key, final Map<String, ?> values) {
        final String body = configurations.file("messages.yml").getString(key);
        if (body == null) {
            audiences.sender(sender).sendMessage(Component.text("Missing message: " + key));
            return;
        }
        if (!body.isEmpty()) audiences.sender(sender).sendMessage(parse(body, values, smallCapsFor(sender)));
    }

    public void sendRaw(final CommandSender sender, final String miniMessageText) {
        audiences.sender(sender).sendMessage(parse(miniMessageText, Map.of(), smallCapsFor(sender)));
    }

    public void sendRaw(final CommandSender sender, final String miniMessageText, final Map<String, ?> values) {
        audiences.sender(sender).sendMessage(parse(miniMessageText, values, smallCapsFor(sender)));
    }

    public void actionBar(final Player player, final String miniMessageText) {
        actionBar(player, miniMessageText, Map.of());
    }

    public void actionBar(final Player player, final String miniMessageText, final Map<String, ?> values) {
        if (com.dravorax.essentialsdx.settings.PlayerPreferences.permits(this, player.getUniqueId(),
                com.dravorax.essentialsdx.settings.Preference.ACTION_BARS))
            audiences.player(player).sendActionBar(parse(miniMessageText, values));
    }

    public Component parse(final String template, final Map<String, ?> values) {
        return parse(template, values, configurations.file("appearance.yml")
                .getBoolean("typography.small-caps", true));
    }

    private Component parse(final String template, final Map<String, ?> values, final boolean smallCaps) {
        final List<TagResolver> resolvers = new ArrayList<>(values.size());
        values.forEach((name, value) -> {
            if (!SAFE_TAG.matcher(name).matches()) {
                throw new IllegalArgumentException("Unsafe placeholder name: " + name);
            }
            resolvers.add(TagResolver.resolver(name, Tag.inserting(Component.text(String.valueOf(value)))));
        });
        // MiniMessage text placeholders do not interpolate quoted click arguments.
        // Resolve the argument as plain text, never by reparsing player-controlled markup.
        resolvers.add(TagResolver.resolver("click", (arguments, context) -> {
            final String actionName = arguments.popOr("Click action is missing").value();
            final ClickEvent.Action action = ClickEvent.Action.NAMES.value(actionName);
            if (action == null) throw context.newException("Unknown click action: " + actionName);
            final String argument = arguments.popOr("Click value is missing").value();
            return Tag.styling(ClickEvent.clickEvent(action, interpolateArgument(argument, values)));
        }));
        return miniMessage.deserialize(smallCaps ? SmallCaps.template(template) : template,
                TagResolver.resolver(palette(), TagResolver.resolver(resolvers)));
    }

    static String interpolateArgument(final String argument, final Map<String, ?> values) {
        final var matcher = ARGUMENT_TAG.matcher(argument);
        final StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            final Object value = values.get(matcher.group(1));
            matcher.appendReplacement(result, java.util.regex.Matcher.quoteReplacement(
                    value == null ? matcher.group() : String.valueOf(value)));
        }
        return matcher.appendTail(result).toString();
    }

    public String legacy(final String template, final Map<String, ?> values) {
        return legacy.serialize(parse(template, values));
    }

    public String menuLegacy(final String template, final Map<String, ?> values) {
        // An explicit reset suppresses Minecraft's inherited item-name/lore italics.
        return "§r" + legacy(template, values);
    }

    public String legacyUserInput(final String input, final boolean allowMiniMessage) {
        if (allowMiniMessage && input.indexOf('&') >= 0 && input.indexOf('<') < 0) {
            return legacy.serialize(LegacyComponentSerializer.builder()
                    .character('&').hexColors().useUnusualXRepeatedCharacterHexFormat().build()
                    .deserialize(input));
        }
        return legacy.serialize(miniMessage.deserialize(allowMiniMessage ? input : miniMessage.escapeTags(input),
                palette()));
    }

    public String configuredLegacy(final String file, final String path, final String fallback) {
        return legacy(configurations.file(file).getString(path, fallback), Map.of());
    }

    public void sound(final Player player, final String key, final float volume, final float pitch) {
        playSound(player, configurations.file("messages.yml").getString("sounds." + key), volume, pitch);
    }

    public void playSound(final Player player, final String sound, final float volume, final float pitch) {
        if (sound == null || sound.isBlank() || sound.equalsIgnoreCase("NONE")) return;
        final var appearance = configurations.file("appearance.yml");
        if (!appearance.getBoolean("sounds.enabled", true)
                || !com.dravorax.essentialsdx.settings.PlayerPreferences.permits(this, player.getUniqueId(),
                com.dravorax.essentialsdx.settings.Preference.SOUNDS)) {
            return;
        }
        final double multiplier = appearance.getDouble("sounds.volume-multiplier", 1.0);
        final float safeMultiplier = Double.isFinite(multiplier)
                ? (float) Math.max(0.0, Math.min(2.0, multiplier)) : 1.0f;
        final float safeVolume = Float.isFinite(volume) ? Math.max(0, Math.min(2, volume)) : 0.5f;
        final float safePitch = Float.isFinite(pitch) ? Math.max(0.5f, Math.min(2, pitch)) : 1.0f;
        player.playSound(player.getLocation(), sound, safeVolume * safeMultiplier, safePitch);
    }

    private boolean smallCapsFor(final CommandSender sender) {
        final var appearance = configurations.file("appearance.yml");
        return appearance.getBoolean("typography.small-caps", true)
                && (sender instanceof Player || appearance.getBoolean("typography.console-small-caps", false));
    }

    private TagResolver palette() {
        final var source = configurations.file("appearance.yml");
        if (paletteSource != source) {
            synchronized (this) {
                if (paletteSource != source) {
                    final Tag red = color(source, "red", 0xFB7185);
                    final Tag green = color(source, "green", 0xB9F541);
                    final Tag orange = color(source, "orange", 0xFBBF24);
                    final Tag lime = color(source, "lime", 0xB9F541);
                    final Tag aqua = color(source, "aqua", 0x67E8F9);
                    final Tag heading = color(source, "heading", 0x7DD3FC);
                    brandTags = TagResolver.builder().tag("red", red).tag("negative", red)
                            .tag("green", green).tag("positive", green)
                            .tag("orange", orange).tag("warning", orange)
                            .tag("aqua", aqua).tag("secondary", aqua)
                            .tag("lime", lime).tag("accent", lime)
                            .tag("heading", heading).tag("sky", heading)
                            .tag("title", color(source, "title", 0x164E63))
                            .tag("body", color(source, "body", 0xEAF7FF))
                            .tag("action", color(source, "action", 0xB9F541))
                            .tag("muted", color(source, "muted", 0xB3C6D9)).build();
                    paletteSource = source;
                }
            }
        }
        return brandTags;
    }

    private static Tag color(final org.bukkit.configuration.file.YamlConfiguration source,
                             final String name, final int fallback) {
        final TextColor color = TextColor.fromHexString(source.getString("palette." + name, ""));
        return Tag.styling(color == null ? TextColor.color(fallback) : color);
    }

    public void menuPresentation(com.dravorax.essentialsdx.menu.MenuPresentation presentation) {
        menuPresentation = presentation;
    }

    public com.dravorax.essentialsdx.menu.MenuPresentation menuPresentation() {
        return menuPresentation;
    }

    @Override
    public void close() {
        if (menuPresentation != null) menuPresentation.close();
        audiences.close();
    }
}
