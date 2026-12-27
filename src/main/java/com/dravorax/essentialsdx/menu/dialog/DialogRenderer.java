package com.dravorax.essentialsdx.menu.dialog;

import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.temporal.TemporalAmount;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Optional native Paper dialog surface. Call display methods on the player's owner thread. */
public final class DialogRenderer implements Listener, AutoCloseable {
    static final String INPUT_KEY = "essentialsdx_text";
    static final Duration ACTION_LIFETIME = Duration.ofMinutes(5);
    private static final int MAX_ENTRIES = 64;
    private static final int MAX_BUTTONS = 2_048;
    private static final int MAX_WIDTH = 1_024;
    private static final int MAX_INPUT = 2_048;
    private final NativeApi api = NativeApi.load();
    private final DialogActionRegistry gridActions = new DialogActionRegistry();
    private final AtomicBoolean gridFailureLogged = new AtomicBoolean();
    private GridApi grid;
    private Logger logger;

    public static DialogRenderer install(JavaPlugin plugin) {
        var renderer = new DialogRenderer();
        if (renderer.api == null) return renderer;
        renderer.logger = plugin.getLogger();
        try {
            var api = new GridApi(renderer.api.nativeAdventure);
            Bukkit.getPluginManager().registerEvents(renderer, plugin);
            Bukkit.getPluginManager().registerEvent(api.event, renderer, EventPriority.MONITOR,
                    (listener, event) -> api.clicked(event, renderer.gridActions), plugin);
            renderer.grid = api;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unsupported) {
            renderer.reportGridFailure("could not initialize", unsupported);
        }
        return renderer;
    }

    public record Preview(ItemStack item, Component caption) {
        public Preview {
            item = Objects.requireNonNull(item, "item").clone();
        }

        @Override public ItemStack item() {
            return item.clone();
        }
    }

    public record Line(Component text, DialogSprite sprite) { }

    public record Button(String id, Component label, Component tooltip, DialogSprite sprite, int width, boolean readsInput) {
        public Button(String id, Component label, Component tooltip) {
            this(id, label, tooltip, null);
        }

        public Button(String id, Component label, Component tooltip, DialogSprite sprite) {
            this(id, label, tooltip, sprite, 0, "submit".equals(id));
        }

        public Button {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(label, "label");
            if (id.isBlank()) throw new IllegalArgumentException("Dialog action needs an identifier");
            if (width < 0 || width > MAX_WIDTH) throw new IllegalArgumentException("Invalid dialog button width");
        }

        int widthOr(int fallback) { return width == 0 ? fallback : width; }
    }

    public record TextInput(Component label, String initial, int maxLength, int width, boolean labelVisible) {
        public TextInput(Component label, String initial, int maxLength) {
            this(label, initial, maxLength, 0, true);
        }

        public TextInput {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(initial, "initial");
            if (width < 0 || width > MAX_WIDTH || maxLength < 1 || maxLength > MAX_INPUT || !validText(initial, maxLength)) {
                throw new IllegalArgumentException("Invalid dialog text input");
            }
        }

        int widthOr(int fallback) { return width == 0 ? fallback : width; }
    }

    public record View(Component title, List<Line> lines, List<Preview> previews,
                       List<Button> buttons, TextInput input, int columns, boolean canCloseWithEscape, Button exit) {
        public View(Component title, List<Line> lines, List<Preview> previews, List<Button> buttons, TextInput input) {
            this(title, lines, previews, buttons, input, buttons.size() > 3 ? 2 : 1, true, null);
        }

        public View {
            Objects.requireNonNull(title, "title");
            lines = List.copyOf(lines);
            previews = List.copyOf(previews);
            buttons = List.copyOf(buttons);
            if (columns < 1 || columns > 4 || lines.size() + previews.size() > MAX_ENTRIES
                    || buttons.size() > MAX_BUTTONS || (input != null && buttons.isEmpty())) {
                throw new IllegalArgumentException("Invalid dialog layout");
            }
            var identifiers = new HashSet<String>();
            for (var button : buttons) {
                if (!identifiers.add(button.id())) throw new IllegalArgumentException("Duplicate dialog action");
            }
            if (exit != null && !identifiers.add(exit.id())) throw new IllegalArgumentException("Duplicate exit action");
        }

        TextInput inputFor(Button button) { return button.readsInput() ? input : null; }

        int defaultButtonWidth() {
            return switch (columns) {
                case 1 -> 232;
                case 2 -> 142;
                case 3 -> 94;
                default -> 72;
            };
        }
    }

    public boolean available() {
        return api != null;
    }

    /**
     * The callback can arrive on a platform-managed thread. Callers should
     * schedule owner-thread work and validate their current menu session there.
     */
    public boolean show(Player player, View view, BiConsumer<String, String> action) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(action, "action");
        gridActions.remove(player);
        if (api == null || view.buttons().size() > MAX_ENTRIES) return false;
        try {
            api.open(player, view, action, null, null);
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
            return false;
        }
    }

    public boolean showGrid(Player player, View view, BiConsumer<String, String> action) {
        if (grid == null) return false;
        var registration = gridActions.register(player, view, action);
        try {
            api.open(player, view, action, grid, registration);
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
            gridActions.remove(player, registration);
            reportGridFailure("could not open", unavailable);
            return false;
        }
    }

    private void reportGridFailure(String operation, Throwable failure) {
        if (logger == null || !gridFailureLogged.compareAndSet(false, true)) return;
        while (failure instanceof InvocationTargetException && failure.getCause() != null) failure = failure.getCause();
        var stack = failure.getStackTrace();
        String origin = stack.length == 0 ? "" : " in " + stack[0].getClassName() + "." + stack[0].getMethodName();
        // Log only implementation details. An exception message may contain the dialog or its search text.
        logger.warning("Native Paper item picker " + operation + " (" + failure.getClass().getSimpleName()
                + origin + "). Using the inventory picker.");
    }

    public boolean close(Player player) {
        gridActions.remove(player);
        if (api == null) return false;
        try {
            api.closeDialog.invoke(player);
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
            return false;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent event) {
        gridActions.remove(event.getPlayer());
    }

    @Override public void close() {
        gridActions.clear();
    }

    static boolean validText(String value, int limit) {
        return value != null && value.length() <= limit && value.codePoints().noneMatch(Character::isISOControl);
    }

    private static final class NativeApi {
        private static final String PAPER = "io.papermc.paper.";
        private static final String DATA = PAPER + "registry.data.dialog.";
        private final Method showDialog, closeDialog, dialogCreate, builderEmpty, builderBase, builderType;
        private final Method baseCreate, plainMessage, itemBody, textInput, buttonCreate, multiAction, notice, noticeWithAction;
        private final Method customClick, callbackAccept, responseText, nativeDeserialize;
        private final Object afterAction, callbackOptions, nativeSerializer;
        private final Class<?> callbackType;
        private final String nativeAdventure;

        private NativeApi() throws ReflectiveOperationException {
            var dialog = type(PAPER + "dialog.Dialog");
            var base = type(DATA + "DialogBase");
            var component = base.getMethod("title").getReturnType();
            var afterAction = type(DATA + "DialogBase$DialogAfterAction");
            var body = type(DATA + "body.DialogBody");
            var plain = type(DATA + "body.PlainMessageDialogBody");
            var actionButton = type(DATA + "ActionButton");
            var dialogType = type(DATA + "type.DialogType");
            var dialogAction = type(DATA + "action.DialogAction");
            var input = type(DATA + "input.DialogInput");
            var builder = type(DATA + "DialogRegistryEntry$Builder");
            var response = type(PAPER + "dialog.DialogResponseView");
            var factory = type(PAPER + "registry.RegistryBuilderFactory");
            nativeAdventure = component.getPackageName();

            var audience = type(nativeAdventure.replace(".text", ".audience.Audience"));
            if (!audience.isAssignableFrom(Player.class)) throw new ClassNotFoundException("Paper dialog audience");
            closeDialog = audience.getMethod("closeDialog");
            showDialog = audience.getMethod("showDialog", type(nativeAdventure.replace(".text", ".dialog.DialogLike")));
            dialogCreate = dialog.getMethod("create", Consumer.class);
            builderEmpty = factory.getMethod("empty");
            builderBase = builder.getMethod("base", base);
            builderType = builder.getMethod("type", dialogType);
            baseCreate = base.getMethod("create", component, component, boolean.class, boolean.class, afterAction, List.class, List.class);
            this.afterAction = afterAction.getField("NONE").get(null);
            plainMessage = body.getMethod("plainMessage", component, int.class);
            itemBody = body.getMethod("item", ItemStack.class, plain, boolean.class, boolean.class, int.class, int.class);
            textInput = input.getMethod("text", String.class, int.class, component, boolean.class, String.class, int.class,
                    type(DATA + "input.TextDialogInput$MultilineOptions"));
            buttonCreate = actionButton.getMethod("create", component, component, int.class, dialogAction);
            multiAction = dialogType.getMethod("multiAction", List.class, actionButton, int.class);
            notice = dialogType.getMethod("notice");
            noticeWithAction = dialogType.getMethod("notice", actionButton);

            callbackType = type(DATA + "action.DialogActionCallback");
            callbackAccept = callbackType.getMethod("accept", response, audience);
            responseText = response.getMethod("getText", String.class);
            var options = type(nativeAdventure + ".event.ClickCallback$Options");
            var optionsBuilder = options.getMethod("builder");
            var optionsBuilderType = optionsBuilder.getReturnType();
            var optionValues = optionsBuilder.invoke(null);
            optionsBuilderType.getMethod("uses", int.class).invoke(optionValues, 1);
            optionsBuilderType.getMethod("lifetime", TemporalAmount.class).invoke(optionValues, ACTION_LIFETIME);
            callbackOptions = optionsBuilderType.getMethod("build").invoke(optionValues);
            customClick = dialogAction.getMethod("customClick", callbackType, options);

            // Use the server's Adventure classes for native parameters. Discover
            // them from a Paper signature to avoid changing package names when shaded.
            var gson = type(nativeAdventure + ".serializer.gson.GsonComponentSerializer");
            nativeSerializer = gson.getMethod("gson").invoke(null);
            nativeDeserialize = gson.getMethod("deserialize", Object.class);
        }

        private static Class<?> type(String name) throws ClassNotFoundException {
            return Class.forName(name, false, DialogRenderer.class.getClassLoader());
        }

        private static NativeApi load() {
            try {
                return new NativeApi();
            } catch (ReflectiveOperationException | LinkageError | RuntimeException unsupported) {
                return null;
            }
        }

        private void open(Player player, View view, BiConsumer<String, String> callback, GridApi grid,
                          DialogActionRegistry.Registration registration) throws ReflectiveOperationException {
            var body = new ArrayList<Object>();
            for (Preview preview : view.previews()) {
                Object caption = preview.caption() == null ? null : plainMessage.invoke(null, convert(preview.caption()), 116);
                body.add(itemBody.invoke(null, preview.item(), caption, false, false, 24, 24));
            }
            for (Line line : view.lines()) body.add(paragraph(line.text(), line.sprite()));
            var input = view.input();
            List<Object> inputs = input == null ? List.of() : List.of(textInput.invoke(null, INPUT_KEY, input.widthOr(250),
                    convert(input.label()), input.labelVisible(), input.initial(), input.maxLength(), null));
            Object base = baseCreate.invoke(null, convert(view.title()), null, view.canCloseWithEscape(), false, afterAction, body, inputs);
            var viewer = new WeakReference<>(player);
            var active = new AtomicBoolean();
            var buttons = new ArrayList<Object>(view.buttons().size());
            for (Button button : view.buttons()) {
                var text = view.inputFor(button);
                Object action = grid == null
                        ? customClick.invoke(null, bind(viewer, active, button.id(), text, callback), callbackOptions)
                        : grid.action(registration.key(buttons.size()), text != null);
                buttons.add(button(button, view.defaultButtonWidth(), action));
            }
            Object exit = null;
            if (view.exit() != null) {
                var exitButton = view.exit();
                var text = view.inputFor(exitButton);
                Object action = grid == null
                        ? customClick.invoke(null, bind(viewer, active, exitButton.id(), text, callback), callbackOptions)
                        : grid.action(registration.key(buttons.size()), text != null);
                exit = button(exitButton, 152, action);
            }
            Object type = buttons.isEmpty()
                    ? (exit == null ? notice.invoke(null) : noticeWithAction.invoke(null, exit))
                    : multiAction.invoke(null, buttons, exit, view.columns());
            Consumer<Object> initialize = factory -> {
                try {
                    Object builder = builderEmpty.invoke(factory);
                    builderBase.invoke(builder, base);
                    builderType.invoke(builder, type);
                } catch (ReflectiveOperationException failure) {
                    throw new IllegalStateException("Native dialog setup failed", failure);
                }
            };
            showDialog.invoke(player, dialogCreate.invoke(null, initialize));
            active.set(true);
        }

        private Object button(Button button, int width, Object action) throws ReflectiveOperationException {
            return buttonCreate.invoke(null, convert(button.label(), button.sprite()), button.tooltip() == null ? null
                    : nativeDeserialize.invoke(nativeSerializer, displayJson(button.tooltip())), button.widthOr(width), action);
        }

        private Object bind(WeakReference<Player> viewer, AtomicBoolean active, String id, TextInput input,
                            BiConsumer<String, String> callback) {
            return Proxy.newProxyInstance(callbackType.getClassLoader(), new Class<?>[]{callbackType}, (self, method, args) -> {
                if (!method.equals(callbackAccept)) {
                    return switch (method.getName()) {
                        case "equals" -> self == args[0];
                        case "hashCode" -> System.identityHashCode(self);
                        case "toString" -> "EssentialsDX dialog action";
                        default -> throw new UnsupportedOperationException(method.getName());
                    };
                }
                Player expected = viewer.get();
                if (expected == null || args[1] != expected || !active.get()) return null;
                String value = null;
                if (input != null) {
                    try {
                        if (args[0] == null) return null;
                        value = (String) responseText.invoke(args[0], INPUT_KEY);
                    } catch (ReflectiveOperationException invalidPayload) {
                        return null;
                    }
                    if (!validText(value, input.maxLength())) return null;
                }
                if (active.compareAndSet(true, false)) callback.accept(id, value);
                return null;
            });
        }

        private Object paragraph(Component text, DialogSprite sprite) throws ReflectiveOperationException {
            return text == null ? null : plainMessage.invoke(null, convert(text, sprite), 272);
        }

        private Object convert(Component text) throws ReflectiveOperationException {
            return convert(text, null);
        }

        private Object convert(Component text, DialogSprite sprite) throws ReflectiveOperationException {
            if (text == null) return null;
            try {
                return nativeDeserialize.invoke(nativeSerializer, neutralJson(text, sprite));
            } catch (java.lang.reflect.InvocationTargetException unsupportedSprite) {
                if (sprite == null) throw unsupportedSprite;
                return nativeDeserialize.invoke(nativeSerializer, neutralJson(text, null));
            }
        }
    }

    private static final class GridApi {
        private final Class<? extends Event> event;
        private final Class<?> gameConnection;
        private final Method identifier, namespace, path, connection, player, response, responseText;
        private final Method createKey, fixedClick, staticAction, dynamicClick;
        private final Object emptyPayload;

        private GridApi(String adventure) throws ReflectiveOperationException {
            event = NativeApi.type(NativeApi.PAPER + "event.player.PlayerCustomClickEvent").asSubclass(Event.class);
            gameConnection = NativeApi.type(NativeApi.PAPER + "connection.PlayerGameConnection");
            identifier = event.getMethod("getIdentifier");
            var key = identifier.getReturnType();
            namespace = key.getMethod("namespace");
            path = key.getMethod("value");
            connection = event.getMethod("getCommonConnection");
            player = gameConnection.getMethod("getPlayer");
            response = event.getMethod("getDialogResponseView");
            responseText = response.getReturnType().getMethod("getText", String.class);
            createKey = key.getMethod("key", String.class, String.class);
            var tag = NativeApi.type(adventure.replace(".text", ".nbt.api.BinaryTagHolder"));
            var clickEvent = NativeApi.type(adventure + ".event.ClickEvent");
            var dialogAction = NativeApi.type(NativeApi.DATA + "action.DialogAction");
            emptyPayload = tag.getMethod("binaryTagHolder", String.class).invoke(null, "{}");
            fixedClick = clickEvent.getMethod("custom", key, tag);
            staticAction = dialogAction.getMethod("staticAction", clickEvent);
            dynamicClick = dialogAction.getMethod("customClick", key, tag);
        }

        Object action(String path, boolean readsInput) throws ReflectiveOperationException {
            Object key = createKey.invoke(null, DialogActionRegistry.NAMESPACE, path);
            return readsInput ? dynamicClick.invoke(null, key, null)
                    : staticAction.invoke(null, fixedClick.invoke(null, key, emptyPayload));
        }

        void clicked(Event event, DialogActionRegistry actions) {
            try {
                Object key = identifier.invoke(event);
                String scope = (String) namespace.invoke(key);
                if (!DialogActionRegistry.NAMESPACE.equals(scope)) return;
                Object viewer = connection.invoke(event);
                if (!gameConnection.isInstance(viewer)) return;
                actions.clicked((Player) player.invoke(viewer), scope, (String) path.invoke(key), () -> readInput(event));
            } catch (ReflectiveOperationException malformed) {
                // An unexpected platform callback never triggers an action.
            }
        }

        private String readInput(Event event) {
            try {
                Object values = response.invoke(event);
                return values == null ? null : (String) responseText.invoke(values, INPUT_KEY);
            } catch (ReflectiveOperationException malformed) {
                return null;
            }
        }
    }

    static String displayJson(Component text) {
        var tree = GsonComponentSerializer.gson().serializeToTree(text);
        stripStyle(tree, false);
        return tree.toString();
    }

    static String neutralJson(Component text, DialogSprite sprite) {
        var tree = GsonComponentSerializer.gson().serializeToTree(text);
        stripStyle(tree, true);
        if (sprite == null) return tree.toString();
        var icon = new com.google.gson.JsonObject();
        icon.addProperty("object", "atlas");
        icon.addProperty("atlas", sprite.atlas());
        icon.addProperty("sprite", sprite.path());
        var spacer = new com.google.gson.JsonObject();
        spacer.addProperty("text", "  ");
        var parts = new com.google.gson.JsonArray();
        parts.add(icon);
        parts.add(spacer);
        parts.add(tree);
        var root = new com.google.gson.JsonObject();
        root.addProperty("text", "");
        root.add("extra", parts);
        return root.toString();
    }

    private static void stripStyle(com.google.gson.JsonElement part, boolean neutral) {
        if (part.isJsonArray()) {
            for (var child : part.getAsJsonArray()) stripStyle(child, neutral);
        } else if (part.isJsonObject()) {
            var object = part.getAsJsonObject();
            object.remove("clickEvent");
            object.remove("hoverEvent");
            object.remove("click_event");
            object.remove("hover_event");
            object.remove("insertion");
            if (neutral) {
                object.remove("color");
                object.remove("bold");
                object.remove("italic");
                object.remove("shadow_color");
                object.remove("shadowColor");
                object.remove("font");
                object.remove("obfuscated");
            }
            for (var child : object.entrySet()) stripStyle(child.getValue(), neutral);
        }
    }
}
