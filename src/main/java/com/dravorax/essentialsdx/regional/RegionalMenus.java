package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.menu.MenuPresentation;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;

/** One action per reviewed view. All clicks/drags are cancelled; actions run on
 * the next entity tick, and the travel layer rechecks access/ownership again. */
final class RegionalMenus implements Listener {
    private static final int[] CARDS = {20,22,24,29,31,33,38,40,42};
    private static final String FILE = "modules/multiregion/menu.yml";
    private final RegionalSettings settings; private final ConfigurationManager configs;
    private final MessageService messages; private final PlatformScheduler scheduler;
    private final RegionalTravel travel;
    private final RegionalSpawns spawns;
    RegionalMenus(RegionalSettings settings, ConfigurationManager configs, MessageService messages, PlatformScheduler scheduler, RegionalTravel travel, RegionalSpawns spawns) {
        this.settings = settings; this.configs = configs; this.messages = messages; this.scheduler = scheduler; this.travel = travel; this.spawns = spawns;
    }
    private static final class View implements InventoryHolder {
        Inventory inventory; final UUID owner; final long revision; final Object stamp;
        final Map<Integer, Consumer<Player>> actions = new HashMap<>(); boolean used;
        View(UUID owner, long revision, Object stamp) { this.owner = owner; this.revision = revision; this.stamp = stamp; }
        @Override public Inventory getInventory() { return inventory; }
    }
    void open(Player player, String kind) { open(player, kind, 0); }
    private void open(Player player, String kind, int requestedPage) {
        var file = configs.file(FILE);
        var choices = settings.destinations().values().stream().filter(choice -> !kind.equals("RTP") || choice.rtp())
                .filter(choice -> choice.permission().isBlank() || player.hasPermission(choice.permission())).toList();
        int page = Math.max(0, Math.min(requestedPage, Math.max(0, (choices.size() - 1) / CARDS.length)));
        Object stamp = spawns.stamp(player);
        if (stamp == null) {
            travel.say(player, "unavailable", "<orange>Your worker session is still starting. Try again shortly.</orange>");
            return;
        }
        var view = new View(player.getUniqueId(), configs.revision(), stamp);
        view.inventory = MenuPresentation.create(messages, view, 54, messages.legacy(file.getString(kind.toLowerCase(Locale.ROOT) + "-title", "<title>Choose a region</title>"), Map.of()), "regional-" + kind.toLowerCase(Locale.ROOT));
        Material filler = Material.matchMaterial(file.getString("filler-material", "BLACK_STAINED_GLASS_PANE"));
        if (filler == null || !filler.isItem() || filler.isAir()) filler = Material.BLACK_STAINED_GLASS_PANE;
        for (int slot = 0; slot < 54; slot++) if (file.getBoolean("fill-unused-slots", false)
                || file.getBoolean("frame-enabled", true) && (slot < 9 || slot >= 45))
            view.inventory.setItem(slot, item(filler, " ", List.of(), Map.of()));
        view.inventory.setItem(4, item(Material.COMPASS, file.getString("heading", "<aqua>Choose your region</aqua>"), List.of(), Map.of()));
        int onPage = Math.min(CARDS.length, choices.size() - page * CARDS.length);
        int[] positions = onPage==1 ? new int[]{22} : onPage==2 ? new int[]{20,24} : CARDS;
        for (int i = 0; i < CARDS.length && page * CARDS.length + i < choices.size(); i++) {
            var choice = choices.get(page * CARDS.length + i);
            view.inventory.setItem(positions[i], item(Material.matchMaterial(choice.material()), file.getString("card-name", "<lime><label></lime>"), file.getStringList("card-lore"),
                    Map.of("label", choice.label(), "region", choice.region(), "world", choice.world())));
            view.actions.put(positions[i], actor -> {
                MenuPresentation.close(messages, actor);
                if (kind.equals("SPAWN")) spawns.go(actor, "SPAWN", choice, () -> true);
                else travel.choose(actor, kind, choice);
            });
        }
        if (choices.isEmpty()) view.inventory.setItem(22, item(Material.BARRIER, file.getString("empty", "No destinations configured"), List.of(), Map.of()));
        if (page > 0) { view.inventory.setItem(45, item(Material.ARROW, file.getString("previous", "Previous"), List.of(), Map.of())); view.actions.put(45, actor -> open(actor, kind, page - 1)); }
        if ((page + 1) * CARDS.length < choices.size()) { view.inventory.setItem(53, item(Material.ARROW, file.getString("next", "Next"), List.of(), Map.of())); view.actions.put(53, actor -> open(actor, kind, page + 1)); }
        view.inventory.setItem(49, item(Material.RED_DYE, file.getString("close", "Close"), List.of(), Map.of()));
        view.actions.put(49, viewer -> MenuPresentation.close(messages, viewer));
        MenuPresentation.open(messages, player, view.inventory, view.actions.keySet(),
                (slot, click) -> select(player, view, slot, click));
        messages.sound(player, "menu-open", .45f, 1.25f);
    }
    private ItemStack item(Material material, String name, List<String> lore, Map<String, ?> values) {
        var item = new ItemStack(material == null ? Material.ENDER_PEARL : material); var meta = item.getItemMeta();
        if (meta != null) { meta.setDisplayName(messages.menuLegacy(name, values)); meta.setLore(lore.stream().map(line -> messages.menuLegacy(line, values)).toList()); item.setItemMeta(meta); }
        return item;
    }
    @EventHandler public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof View view)) return;
        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player actor) select(actor, view, event.getRawSlot(), event.getClick());
    }

    private void select(Player actor, View view, int slot, ClickType click) {
        if (!view.owner.equals(actor.getUniqueId()) || view.used
                || view.revision != configs.revision() || !view.stamp.equals(spawns.stamp(view.owner)) || click != ClickType.LEFT) return;
        var action = view.actions.get(slot); if (action == null) return;
        view.used = true;
        scheduler.runEntity(actor, () -> {
            if (actor.isOnline() && MenuPresentation.currentInventory(messages, actor) == view.inventory && view.revision == configs.revision() && view.stamp.equals(spawns.stamp(view.owner))) action.accept(actor);
        }, () -> { });
    }
    @EventHandler public void drag(InventoryDragEvent event) { if (event.getView().getTopInventory().getHolder() instanceof View) event.setCancelled(true); }
}
