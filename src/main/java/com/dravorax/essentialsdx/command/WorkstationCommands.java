package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.MenuType;
import org.bukkit.inventory.view.builder.InventoryViewBuilder;
import org.bukkit.inventory.view.builder.LocationInventoryViewBuilder;

/** Opens real server-owned menus; recipes, XP, and returning inputs remain vanilla-managed. */
public final class WorkstationCommands {
    public static final String FILE = "modules/workstations/config.yml";

    public enum Station {
        CRAFTING("workbench", "Crafting Table"),
        ANVIL("anvil", "Anvil"),
        GRINDSTONE("grindstone", "Grindstone"),
        SMITHING("smithingtable", "Smithing Table"),
        LOOM("loom", "Loom"),
        ENCHANTING("enchantingtable", "Enchanting Table");

        private final String command;
        private final String displayName;

        Station(final String command, final String displayName) {
            this.command = command;
            this.displayName = displayName;
        }

        public String command() { return command; }

        public String permission() { return "essentialsdx.command." + command; }

        InventoryViewBuilder<? extends InventoryView> builder() {
            // Widen the menu type BEFORE invoking builder(): a switch of builder()
            // calls makes javac insert the very location-builder casts we must avoid.
            final MenuType.Typed<?, ?> menu = switch (this) {
                case CRAFTING -> MenuType.CRAFTING;
                case ANVIL -> MenuType.ANVIL;
                case GRINDSTONE -> MenuType.GRINDSTONE;
                case SMITHING -> MenuType.SMITHING;
                case LOOM -> MenuType.LOOM;
                case ENCHANTING -> MenuType.ENCHANTMENT;
            };
            return menu.builder();
        }
    }

    private final ConfigurationManager configurations;
    private final MessageService messages;
    private final PlatformScheduler scheduler;
    private final Predicate<Player> canMutate;

    public WorkstationCommands(final ConfigurationManager configurations, final MessageService messages,
                               final PlatformScheduler scheduler) {
        this(configurations, messages, scheduler, player -> true);
    }

    public WorkstationCommands(final ConfigurationManager configurations, final MessageService messages,
                               final PlatformScheduler scheduler, final Predicate<Player> canMutate) {
        this.configurations = configurations;
        this.messages = messages;
        this.scheduler = scheduler;
        this.canMutate = Objects.requireNonNull(canMutate, "canMutate");
    }

    public boolean open(final CommandContext context, final Station station) {
        if (context.arguments().length != 0) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", '/' + station.command()));
            return true;
        }
        context.player().ifPresent(player -> scheduler.runEntity(player, () -> open(player, station), () -> { }));
        return true;
    }

    private void open(final Player player, final Station station) {
        if (!canMutate.test(player)) {
            messages.send(player, "error.action-recheck");
            return;
        }
        if (!player.hasPermission(station.permission())) {
            messages.send(player, "error.no-permission");
            return;
        }
        if (!configurations.file(FILE).getBoolean("enabled", true)
                || !configurations.file(FILE).getBoolean("commands." + station.command(), true)
                || !configurations.file(FILE).getBoolean("stations." + station.command() + ".enabled", true)) {
            messages.send(player, "error.module-disabled", Map.of("module", "workstations"));
            return;
        }
        if (configurations.file(FILE).getStringList("disabled-worlds").contains(player.getWorld().getName())) {
            messages.send(player, "workstations.world-disabled");
            return;
        }
        final String title = messages.configuredLegacy(FILE, "stations." + station.command() + ".title",
                "<title>" + station.displayName + "</title>");
        final InventoryViewBuilder<? extends InventoryView> builder = station.builder();
        configurePortable(builder);
        applyTitle(builder, title);
        // No world location: no fake blocks, chunk loads, or remote-region access.
        final InventoryView view = builder.build(player);
        player.openInventory(view);
        if (player.getOpenInventory().getTopInventory() == view.getTopInventory()) {
            messages.sound(player, "workstation-open", 0.35f, 1.15f);
            if (configurations.file(FILE).getBoolean("show-opening-message", true)) {
                messages.send(player, "workstations.opened", Map.of("station", station.displayName));
            }
        }
    }

    /** Some Spigot menus (notably loom) return a standard builder despite their API generic type. */
    static void configurePortable(final InventoryViewBuilder<?> builder) {
        if (builder instanceof LocationInventoryViewBuilder<?> located) {
            located.checkReachable(false);
        }
        // Standard builders create a native menu without a world access/location.
    }

    /** Spigot uses String titles; Paper uses its own, unshaded Adventure Component type. */
    static void applyTitle(final InventoryViewBuilder<?> builder, final String legacyTitle) {
        try {
            final Method titleMethod = java.util.Arrays.stream(InventoryViewBuilder.class.getMethods())
                    .filter(method -> method.getName().equals("title") && method.getParameterCount() == 1)
                    .findFirst().orElseThrow();
            final Class<?> titleType = titleMethod.getParameterTypes()[0];
            final Object title;
            if (titleType == String.class) {
                title = legacyTitle;
            } else {
                // Resolve from the server API's classloader, never EssentialsDX's shaded Kyori copy.
                final String serializerName = titleType.getPackageName()
                        + ".serializer.legacy.LegacyComponentSerializer";
                final Class<?> serializerType = Class.forName(serializerName, true, titleType.getClassLoader());
                final Object serializer = serializerType.getMethod("legacySection").invoke(null);
                title = serializerType.getMethod("deserialize", String.class).invoke(serializer, legacyTitle);
            }
            titleMethod.invoke(builder, title);
        } catch (final ReflectiveOperationException exception) {
            final Throwable cause = exception instanceof InvocationTargetException invocation
                    ? invocation.getCause() : exception;
            throw new IllegalStateException("Server workstation title API is incompatible", cause);
        }
    }
}
