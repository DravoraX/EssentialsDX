package com.dravorax.essentialsdx.menu.dialog;

import java.util.ArrayList;
import java.util.function.BiConsumer;
import net.kyori.adventure.text.Component;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEventCustom;
import net.md_5.bungee.api.dialog.Dialog;
import net.md_5.bungee.api.dialog.DialogBase;
import net.md_5.bungee.api.dialog.MultiActionDialog;
import net.md_5.bungee.api.dialog.NoticeDialog;
import net.md_5.bungee.api.dialog.action.ActionButton;
import net.md_5.bungee.api.dialog.action.CustomClickAction;
import net.md_5.bungee.api.dialog.action.StaticAction;
import net.md_5.bungee.api.dialog.body.DialogBody;
import net.md_5.bungee.api.dialog.body.PlainMessageBody;
import net.md_5.bungee.api.dialog.input.TextInput;
import net.md_5.bungee.chat.ComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCustomClickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Optional native Spigot transport. The server never trusts the client payload. */
public final class SpigotDialogRenderer implements Listener, AutoCloseable {
    private final DialogActionRegistry actions = new DialogActionRegistry();

    public static SpigotDialogRenderer install(JavaPlugin plugin) {
        try {
            Player.class.getMethod("showDialog", Dialog.class);
            Player.class.getMethod("clearDialog");
            PlayerCustomClickEvent.class.getMethod("getId");
            var renderer = new SpigotDialogRenderer();
            Bukkit.getPluginManager().registerEvents(renderer, plugin);
            return renderer;
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return null;
        }
    }

    public boolean show(Player player, DialogRenderer.View view, BiConsumer<String, String> action) {
        return show(player, view, action, false);
    }

    public boolean showGrid(Player player, DialogRenderer.View view, BiConsumer<String, String> action) {
        return show(player, view, action, true);
    }

    private boolean show(Player player, DialogRenderer.View view, BiConsumer<String, String> action, boolean grid) {
        if (view.buttons().isEmpty() && view.exit() == null) {
            actions.remove(player);
            return false;
        }
        var registration = actions.register(player, view, action);
        try {
            var body = new ArrayList<DialogBody>();
            view.previews().forEach(preview -> {
                if (preview.caption() != null) body.add(new PlainMessageBody(convert(preview.caption(),
                        DialogSprite.of(preview.item().getType())), 272));
            });
            view.lines().forEach(line -> body.add(new PlainMessageBody(convert(line.text(), line.sprite()), 272)));
            var base = new DialogBase(convert(view.title(), null)).body(body)
                    .canCloseWithEscape(view.canCloseWithEscape()).pause(false).afterAction(DialogBase.AfterAction.NONE);
            if (view.input() != null) {
                var input = view.input();
                base.inputs(java.util.List.of(new TextInput(DialogRenderer.INPUT_KEY, input.widthOr(232),
                        convert(input.label(), null), input.labelVisible(), input.initial(), input.maxLength())));
            }
            var buttons = new ArrayList<ActionButton>(view.buttons().size());
            for (var button : view.buttons()) {
                buttons.add(button(button, view.defaultButtonWidth(), registration.key(buttons.size()),
                        grid && view.inputFor(button) == null));
            }
            ActionButton exit = view.exit() == null ? null : button(view.exit(), 152, registration.key(buttons.size()),
                    grid && view.inputFor(view.exit()) == null);
            player.showDialog(buttons.isEmpty() ? new NoticeDialog(base, exit)
                    : new MultiActionDialog(base, buttons, view.columns(), exit));
            return true;
        } catch (RuntimeException | LinkageError unavailable) {
            actions.remove(player, registration);
            return false;
        }
    }

    private static ActionButton button(DialogRenderer.Button button, int width, String path, boolean fixed) {
        String key = DialogActionRegistry.NAMESPACE + ":" + path;
        var action = fixed ? new StaticAction(new ClickEventCustom(key, null)) : new CustomClickAction(key);
        return new ActionButton(convert(button.label(), button.sprite()),
                button.tooltip() == null ? null : ComponentSerializer.deserialize(DialogRenderer.displayJson(button.tooltip())),
                button.widthOr(width), action);
    }

    public void close(Player player) {
        actions.remove(player);
        player.clearDialog();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void clicked(PlayerCustomClickEvent event) {
        var key = event.getId();
        actions.clicked(event.getPlayer(), key.getNamespace(), key.getKey(), () -> readInput(event));
    }

    private static String readInput(PlayerCustomClickEvent event) {
        var data = event.getData();
        if (data == null || !data.isJsonObject()) return null;
        var text = data.getAsJsonObject().get(DialogRenderer.INPUT_KEY);
        return text == null || !text.isJsonPrimitive() || !text.getAsJsonPrimitive().isString() ? null : text.getAsString();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent event) {
        actions.remove(event.getPlayer());
    }

    private static BaseComponent convert(Component component, DialogSprite sprite) {
        try {
            return ComponentSerializer.deserialize(DialogRenderer.neutralJson(component, sprite));
        } catch (RuntimeException unsupportedSprite) {
            if (sprite == null) throw unsupportedSprite;
            return ComponentSerializer.deserialize(DialogRenderer.neutralJson(component, null));
        }
    }

    @Override public void close() {
        actions.clear();
    }
}
