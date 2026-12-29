package com.dravorax.essentialsdx.worth;

import com.dravorax.essentialsdx.economy.SellPricing;
import com.dravorax.essentialsdx.economy.SellService;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.event.ProtocolPacketEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemLore;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.util.adventure.AdventureSerializer;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientCreativeInventoryAction;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetCursorItem;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPlayerInventory;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetSlot;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWindowItems;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;

/** A rendering layer over copied network stacks. Normal clicks remain vanilla. */
final class WorthPackets extends PacketListenerAbstract {
    private static final String MARKER = "essentialsdx:worth-tooltip";
    private static final int MAX_CACHED_LINES = 256;
    private static final int MAX_LORE_LINES = 256;
    private final SellService selling;
    private final Logger logger;
    private final Method parseComponent;
    private final Method componentInsertion;
    private final ConcurrentHashMap<String, Object> renderedLines = new ConcurrentHashMap<>();
    private final AtomicBoolean warned = new AtomicBoolean();

    private WorthPackets(SellService selling, Logger logger) {
        super(PacketListenerPriority.NORMAL);
        this.selling = selling;
        this.logger = logger;
        // The release jar relocates its own Adventure. PacketEvents must receive
        // a component from its classloader instead of our relocated component.
        try {
            parseComponent = AdventureSerializer.class.getMethod("parseComponent", String.class);
            componentInsertion = parseComponent.getReturnType().getMethod("insertion");
        } catch (ReflectiveOperationException unavailable) {
            throw new IllegalStateException("PacketEvents item component bridge unavailable", unavailable);
        }
    }

    static Runnable register(SellService selling, Logger logger) {
        var api = PacketEvents.getAPI();
        if (api == null || !api.isInitialized()
                || api.getServerManager().getVersion().isOlderThan(ServerVersion.V_1_21_5)) {
            throw new IllegalStateException("Worth tooltips require initialized PacketEvents and Minecraft 1.21.5 or newer");
        }
        var listener = new WorthPackets(selling, logger);
        api.getEventManager().registerListener(listener);
        return () -> api.getEventManager().unregisterListener(listener);
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        var type = event.getPacketType();
        if (event.isCancelled() || (type != PacketType.Play.Server.WINDOW_ITEMS
                && type != PacketType.Play.Server.SET_SLOT && type != PacketType.Play.Server.SET_CURSOR_ITEM
                && type != PacketType.Play.Server.SET_PLAYER_INVENTORY) || !supports(event)) return;
        var policy = selling.worthPricing().orElse(null);
        if (policy == null) return;

        try {
            boolean changed;
            if (type == PacketType.Play.Server.WINDOW_ITEMS) {
                changed = renderWindow(new WrapperPlayServerWindowItems(event), policy);
            } else if (type == PacketType.Play.Server.SET_SLOT) {
                var slot = new WrapperPlayServerSetSlot(event);
                var original = slot.getItem();
                var displayed = render(original, policy);
                changed = displayed != original;
                if (changed) slot.setItem(displayed);
            } else if (type == PacketType.Play.Server.SET_CURSOR_ITEM) {
                var cursor = new WrapperPlayServerSetCursorItem(event);
                var original = cursor.getStack();
                var displayed = render(original, policy);
                changed = displayed != original;
                if (changed) cursor.setStack(displayed);
            } else {
                var slot = new WrapperPlayServerSetPlayerInventory(event);
                var original = slot.getStack();
                var displayed = render(original, policy);
                changed = displayed != original;
                if (changed) slot.setStack(displayed);
            }
            if (changed) event.markForReEncode(true);
        } catch (RuntimeException | LinkageError incompatible) {
            warn(incompatible);
        }
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.isCancelled() || event.getPacketType() != PacketType.Play.Client.CREATIVE_INVENTORY_ACTION
                || !supports(event)) return;
        // Creative clients submit full stacks, so remove our marked line before
        // the native server stores the submitted stack. Modern normal clicks send
        // slot hashes; they stay under the server's usual reconciliation.
        try {
            var packet = new WrapperPlayClientCreativeInventoryAction(event);
            var original = packet.getItemStack();
            var clean = strip(original);
            if (clean != original) {
                packet.setItemStack(clean);
                event.markForReEncode(true);
            }
        } catch (RuntimeException | LinkageError incompatible) {
            warn(incompatible);
        }
    }

    private boolean renderWindow(WrapperPlayServerWindowItems window, SellPricing policy) {
        var items = window.getItems();
        List<ItemStack> copy = null;
        for (int slot = 0; slot < items.size(); slot++) {
            var original = items.get(slot);
            var displayed = render(original, policy);
            if (displayed == original) continue;
            if (copy == null) copy = new ArrayList<>(items);
            copy.set(slot, displayed);
        }
        var carried = window.getCarriedItem().orElse(null);
        var displayed = render(carried, policy);
        if (copy != null) window.setItems(copy);
        if (displayed != carried) window.setCarriedItem(displayed);
        return copy != null || displayed != carried;
    }

    private ItemStack render(ItemStack original, SellPricing policy) {
        if (original == null || original.isEmpty()) return original;
        var material = original.getType().getName();
        if (!"minecraft".equals(material.getNamespace())) return original;
        var value = policy.stackValue(material.getKey(), original.getAmount());
        if (value.signum() <= 0) return original;
        if (policy.protectCustomItems() && original.hasComponentPatches()) {
            // This conversion only inspects a detached packet stack. The fast
            // path for ordinary stacks never constructs a native item.
            try {
                if (policy.protects(SpigotConversionUtil.toBukkitItemStack(original))) return original;
            } catch (RuntimeException | LinkageError incompatible) {
                warn(incompatible);
                return original;
            }
        }

        List<?> lore = original.getComponent(ComponentTypes.LORE).map(ItemLore::getLines).orElse(List.of());
        if (lore.size() >= MAX_LORE_LINES || lore.stream().anyMatch(this::generated)) return original;
        var text = policy.lore().replace("<value>", policy.format(value))
                .replace("<amount>", Integer.toString(original.getAmount()));
        List<Object> lines = new ArrayList<>(lore.size() + 1);
        lines.addAll(lore);
        lines.add(renderLine(text));
        var display = original.copy();
        display.setComponent(ComponentTypes.LORE, packetLore(lines));
        return display;
    }

    private ItemStack strip(ItemStack original) {
        if (original == null || original.isEmpty() || !original.hasComponentPatches()) return original;
        var lore = original.getComponent(ComponentTypes.LORE).orElse(null);
        if (lore == null) return original;
        List<?> lines = lore.getLines();
        List<?> kept = lines.stream().filter(line -> !generated(line)).toList();
        if (kept.size() == lines.size()) return original;
        var clean = original.copy();
        if (kept.isEmpty()) {
            // Restore the prototype's original lore state instead of
            // replacing our display line with an explicit empty component.
            var prototype = clean.getType().getComponents(clean.getVersion()).get(ComponentTypes.LORE);
            clean.setComponent(ComponentTypes.LORE, java.util.Optional.ofNullable(prototype));
        } else {
            clean.setComponent(ComponentTypes.LORE, packetLore(kept));
        }
        return clean;
    }

    private Object renderLine(String text) {
        Object cached = renderedLines.get(text);
        if (cached != null) return cached;
        var component = Component.text(text, NamedTextColor.GREEN)
                .decoration(TextDecoration.ITALIC, false).insertion(MARKER);
        var encoded = GsonComponentSerializer.gson().serialize(component);
        final Object line;
        try {
            line = parseComponent.invoke(null, encoded);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not encode Worth lore", failure);
        }
        if (renderedLines.size() < MAX_CACHED_LINES) renderedLines.putIfAbsent(text, line);
        return line;
    }

    private boolean generated(Object line) {
        try {
            return MARKER.equals(componentInsertion.invoke(line));
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not inspect Worth lore", failure);
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static ItemLore packetLore(List<?> lines) {
        return new ItemLore((List) lines);
    }

    private static boolean supports(ProtocolPacketEvent event) {
        var client = event.getUser().getClientVersion();
        return client != null && !client.isOlderThan(ClientVersion.V_1_21_5);
    }

    private void warn(Throwable failure) {
        if (warned.compareAndSet(false, true)) {
            logger.log(Level.WARNING, "Skipped a Worth tooltip update after a compatibility error.", failure);
        }
    }
}
