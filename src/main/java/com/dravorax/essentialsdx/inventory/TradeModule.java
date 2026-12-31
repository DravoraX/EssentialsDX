package com.dravorax.essentialsdx.inventory;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.*;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import static com.dravorax.essentialsdx.kits.KitItems.empty;

/** Two mirrored, non-transferable views over the players' native storage slots. */
public final class TradeModule implements Listener, AutoCloseable {
    public static final String FILE = "modules/trade/config.yml";
    public static final String PERMISSION = "essentialsdx.command.trade";
    private final ConfigurationManager configs;
    private final MessageService messages;
    private final InventoryAccess access;
    private final PlatformScheduler scheduler;
    private final UserStateService users;
    private final Logger log;
    private final Map<UUID, Request> outgoing = new ConcurrentHashMap<>();
    private final Map<UUID, Long> cooldown = new ConcurrentHashMap<>();
    private final Set<UUID> muted = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Deal> deals = new ConcurrentHashMap<>();
    private volatile boolean closed;

    TradeModule(ConfigurationManager configs, MessageService messages, InventoryAccess access, UserStateService users, Logger log) {
        this.configs = configs;
        this.messages = messages;
        this.access = access;
        this.scheduler = access.scheduler();
        this.users = users;
        this.log = log;
    }

    private record Request(Player from, Player to, Object origin, Object destination, long revision, long expires) {}
    private ConfigurationSection config() { return configs.file(FILE); }
    private boolean enabled() {
        return !closed && config().getBoolean("enabled", true) && config().getBoolean("commands.trade", true);
    }
    private void tell(Player p, String text) { messages.sendRaw(p, "<aqua>Trade</aqua> <muted>·</muted> " + text); }
    private boolean visible(Player viewer, Player target) {
        return target != null && viewer != target && viewer.canSee(target) && !users.vanishProtected(target.getUniqueId())
                && !users.ignores(target.getUniqueId(), viewer.getUniqueId())
                && !users.ignores(viewer.getUniqueId(), target.getUniqueId());
    }

    public List<String> suggestions(CommandContext context) {
        if (!(context.sender() instanceof Player p)) return List.of();
        if (context.arguments().length > 1) {
            if (context.arguments().length != 2 || !List.of("accept","deny").contains(context.lowerArgument(0))) return List.of();
            return incoming(p).stream().map(r -> r.from.getName()).toList();
        }
        List<String> names = new ArrayList<>(List.of("accept","deny","cancel","toggle"));
        Bukkit.getOnlinePlayers().stream().filter(other -> visible(p, other)).map(Player::getName).sorted().forEach(names::add);
        return names;
    }

    public boolean command(CommandContext context) {
        context.player().ifPresent(p -> {
            UUID id = p.getUniqueId();
            String verb = context.lowerArgument(0);
            if (verb.equals("cancel")) {
                Deal deal = deals.get(id);
                if (deal != null) deal.end(false, "Trade cancelled.");
                else tell(p, outgoing.remove(id) == null ? "No pending request." : "Request cancelled.");
                return;
            }
            if (deals.containsKey(id)) { tell(p, "Close the current trade first."); return; }
            switch (verb) {
                case "" -> picker(p, 0);
                case "toggle" -> toggle(p);
                case "accept", "deny" -> {
                    var found = incoming(p).stream().filter(r -> context.argument(1).isEmpty()
                            || r.from.getName().equalsIgnoreCase(context.argument(1))).toList();
                    if (found.size() == 1) answer(p, found.getFirst(), verb.equals("accept"));
                    else if (found.isEmpty()) tell(p, "No matching request. It may have expired.");
                    else picker(p, 0);
                }
                case "request" -> request(p, Bukkit.getPlayerExact(context.argument(1)));
                default -> request(p, Bukkit.getPlayerExact(context.argument(0)));
            }
        });
        return true;
    }

    private void toggle(Player p) {
        UUID id = p.getUniqueId();
        if (muted.add(id)) {
            outgoing.values().removeIf(r -> r.to == p || r.from == p);
            tell(p, "Requests off for this session.");
        } else {
            muted.remove(id);
            tell(p, "Requests on.");
        }
    }

    private List<Request> incoming(Player p) {
        return outgoing.values().stream().filter(r -> r.to == p && r.expires > System.nanoTime()
                && r.revision == configs.revision() && visible(p, r.from)).toList();
    }

    private void picker(Player p, int page) {
        var invites = new HashMap<UUID, Request>();
        incoming(p).forEach(r -> invites.put(r.from.getUniqueId(), r));
        var players = Bukkit.getOnlinePlayers().stream().filter(other -> visible(p, other))
                .sorted(Comparator.comparing((Player other) -> !invites.containsKey(other.getUniqueId()))
                        .thenComparing(Player::getName, String.CASE_INSENSITIVE_ORDER)).toList();
        var menu = new Chest(p, messages, config(), "<title>Trade · Choose a player</title>", 54);
        var token = access.token(p);
        int start = page * 36;
        menu.trim(45, 53);
        menu.button(4, "requests", Material.WRITABLE_BOOK, "<aqua>Trade requests</aqua>",
                Map.of("count", invites.size()), "<body><count> pending · Invitations appear first.</body>",
                "<muted>You can also use /trade followed by a name.</muted>");
        for (int i = start; i < Math.min(players.size(), start + 36); i++) {
            var other = players.get(i);
            var values = Map.of("player", other.getName());
            if (invites.containsKey(other.getUniqueId()))
                menu.button(9 + i - start, "incoming", Material.EMERALD, "<lime><player></lime>", values,
                        "<body>Wants to trade with you</body>", "<lime>Left click to accept</lime>", "<red>Right click to decline</red>");
            else menu.button(9 + i - start, "player", Material.PLAYER_HEAD, "<aqua><player></aqua>", values,
                    "<muted>Click to request a trade.</muted>");
        }
        if (start > 0) menu.button(45, "previous", Material.ARROW, "<aqua>Previous</aqua>", Map.of());
        if (start + 36 < players.size()) menu.button(53, "next", Material.ARROW, "<aqua>Next</aqua>", Map.of());
        boolean quiet = muted.contains(p.getUniqueId());
        menu.button(49, quiet ? "off" : "on", quiet ? Material.GRAY_DYE : Material.LIME_DYE,
                quiet ? "<muted>Requests off</muted>" : "<lime>Requests on</lime>", Map.of(), "<body>Click to toggle for this session.</body>");
        menu.show(event -> {
            int slot = event.getRawSlot();
            boolean accept = event.isLeftClick();
            menu.later(scheduler, () -> {
                if (!enabled() || !p.hasPermission(PERMISSION) || !access.current(p, token)) { p.closeInventory(); return; }
                if (slot == 45 && start > 0) picker(p, page - 1);
                else if (slot == 53 && start + 36 < players.size()) picker(p, page + 1);
                else if (slot == 49) { toggle(p); picker(p, page); }
                else if (slot >= 9 && slot < 45 && start + slot - 9 < players.size()) {
                    Player other = players.get(start + slot - 9);
                    Request invite = invites.get(other.getUniqueId());
                    p.closeInventory();
                    if (invite != null) answer(p, invite, accept);
                    else request(p, other);
                }
            });
        }, () -> {});
    }

    @EventHandler(ignoreCancelled = true)
    public void interact(PlayerInteractEntityEvent event) {
        Player p = event.getPlayer();
        if (event.getHand() == EquipmentSlot.HAND && p.isSneaking() && enabled()
                && config().getBoolean("sneak-right-click", true) && p.hasPermission(PERMISSION)
                && empty(p.getInventory().getItemInMainHand()) && event.getRightClicked() instanceof Player other) {
            request(p, other);
        }
    }

    private boolean eligible(Player p) {
        return p.isOnline() && p.hasPermission(PERMISSION) && access.available(p)
                && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE)
                && !muted.contains(p.getUniqueId());
    }

    private boolean pair(Player a, Player b) {
        if (!enabled() || !visible(a,b) || !access.owns(b) || !visible(b,a)
                || !eligible(a) || !eligible(b) || a.getWorld() != b.getWorld()
                || config().getStringList("disabled-worlds").contains(a.getWorld().getName())) return false;
        int range = config().getInt("distance", 32);
        return range == 0 || a.getLocation().distanceSquared(b.getLocation()) <= (double) range * range;
    }

    private void request(Player from, Player to) {
        UUID id = from.getUniqueId();
        if (muted.contains(id)) { tell(from, "Use /trade toggle to enable requests."); return; }
        if (!pair(from, to) || deals.containsKey(id) || deals.containsKey(to.getUniqueId())
                || access.token(from) == null || access.token(to) == null) {
            tell(from, "That player is unavailable. Both players must be nearby and in survival or adventure.");
            return;
        }
        long now = System.nanoTime();
        if (cooldown.getOrDefault(id, now) > now) { tell(from, "Please wait before sending another request."); return; }
        cooldown.put(id, now + config().getInt("cooldown-seconds", 5) * 1_000_000_000L);
        int ttl = config().getInt("request-seconds", 45);
        var request = new Request(from, to, access.token(from), access.token(to), configs.revision(), now + ttl * 1_000_000_000L);
        outgoing.put(id, request);
        scheduler.runLaterEntity(from, () -> {
            if (outgoing.remove(id, request)) tell(from, "Your request expired.");
        }, () -> outgoing.remove(id, request), ttl * 20L);
        messages.sendRaw(from, "<aqua>Trade requested with <player>.</aqua> <muted>/trade cancel to withdraw.</muted>", Map.of("player", to.getName()));
        messages.sendRaw(to, config().getString("invitation", "<aqua><player> wants to trade. Use /trade accept <player>.</aqua>"),
                Map.of("player", from.getName(), "seconds", ttl));
        messages.sound(to, "menu-open", 0.6f, 1.4f);
    }

    private void answer(Player p, Request r, boolean accept) {
        Player other = r.from;
        if (r.to != p || !outgoing.remove(other.getUniqueId(), r) || r.expires <= System.nanoTime()
                || r.revision != configs.revision() || !access.current(p, r.destination) || !access.current(other, r.origin)
                || !access.owns(other)) { tell(p, "This request is no longer available."); return; }
        if (!accept) { tell(p, "Request declined."); tell(other, "Trade request declined."); return; }
        if (!pair(p, other) || !InventoryAccess.idle(p) || !InventoryAccess.idle(other)
                || deals.containsKey(p.getUniqueId()) || deals.containsKey(other.getUniqueId())) {
            tell(p, "Both players must be nearby with menus closed and crafting slots empty.");
            tell(other, "Trade unavailable. Check your distance, menus and crafting slots.");
            return;
        }
        var deal = new Deal(p, other);
        deals.put(p.getUniqueId(), deal);
        deals.put(other.getUniqueId(), deal);
        outgoing.values().removeIf(invite -> invite.to == p || invite.from == p || invite.to == other || invite.from == other);
        deal.open();
    }

    private final class Side {
        final Player player;
        final Object session;
        final Chest menu;
        final Map<Integer, TradePlan.Offer> offers = new LinkedHashMap<>();
        boolean ready;
        ItemStack[] inspecting;

        Side(Player player, Player other) {
            this.player = player;
            session = access.token(player);
            menu = new Chest(player, messages, config(), "<title>Trade · " + other.getName() + "</title>", 54);
            menu.trim(0,8);
            menu.trim(45,53);
        }

        boolean inspect(Side other, int slot) {
            if (slot < 9 || slot >= 45 || slot % 9 == 4) return false;
            var offered = slot % 9 < 4 ? offers : other.offers;
            int index = (slot / 9 - 1) * 4 + (slot % 9 < 4 ? slot % 9 : slot % 9 - 5);
            if (index >= offered.size()) return false;
            var stack = new ArrayList<>(offered.values()).get(index).original();
            if (!stack.getType().name().endsWith("SHULKER_BOX")) return false;
            inspecting = new ItemStack[27];
            if (stack.getItemMeta() instanceof org.bukkit.inventory.meta.BlockStateMeta meta && meta.hasBlockState()
                    && meta.getBlockState() instanceof org.bukkit.block.ShulkerBox box)
                inspecting = InventoryAccess.copy(box.getSnapshotInventory(),27);
            return true;
        }

        int quantity() { return offers.values().stream().mapToInt(TradePlan.Offer::quantity).sum(); }

        boolean change(InventoryClickEvent e) {
            int slot = e.getRawSlot();
            if (slot >= 9 && slot < 45 && slot % 9 < 4) {
                int index = (slot / 9 - 1) * 4 + slot % 9;
                if (index >= offers.size()) return false;
                int source = new ArrayList<>(offers.keySet()).get(index);
                var old = offers.remove(source);
                if (e.isRightClick() && old.quantity() > 1)
                    offers.put(source, new TradePlan.Offer(old.original(), old.quantity() - 1));
                return true;
            }
            int source = e.getSlot();
            if (e.getClickedInventory() != player.getInventory() || source < 0 || source >= 36) return false;
            ItemStack item = player.getInventory().getItem(source);
            if (empty(item)) return false;
            if (item.getAmount() > item.getMaxStackSize() || config().getStringList("blocked-items").stream()
                    .anyMatch(name -> name.equalsIgnoreCase(item.getType().name()))) {
                tell(player, "That stack cannot be traded."); return false;
            }
            var previous = offers.get(source);
            if (previous == null && offers.size() == 16) { tell(player, "Your 16 offer slots are full."); return false; }
            int amount = e.isRightClick() ? 1 + (previous == null ? 0 : previous.quantity()) : item.getAmount();
            if (amount > item.getAmount()) return false;
            if (previous != null && previous.quantity() == amount && item.equals(previous.original())) offers.remove(source);
            else offers.put(source, new TradePlan.Offer(item, amount));
            return true;
        }

        void draw(Side other, int seconds) {
            var values = Map.<String,Object>of("player",other.player.getName(),"give",quantity(),"take",other.quantity(),"seconds",seconds);
            if (inspecting != null) {
                menu.trim(0,8); menu.trim(36,53);
                menu.button(4,"contents",Material.SHULKER_BOX,"<aqua>Shulker contents</aqua>",values,
                        "<body>Read-only inspection · Approval paused</body>", "<muted>Changes return you to the trade.</muted>");
                for (int i = 0; i < 27; i++) menu.inventory.setItem(i+9,inspecting[i]);
                menu.button(49,"return",Material.ARROW,"<aqua>Back to trade</aqua>",values);
                return;
            }
            for (int i = 13; i <= 40; i += 9) menu.trim(i,i);
            menu.trim(45,53);
            menu.button(4,"guide",Material.BOOK,"<aqua>How to trade</aqua>",Map.of(),
                    "<body>Click a stack below to offer it.</body>", "<body>Right click to offer one at a time.</body>",
                    "<muted>Click your offer to remove it.</muted>", "<body>Shift + right click a shulker to inspect it.</body>",
                    "<muted>Any edit resets both ready buttons.</muted>");
            menu.button(1, "give", Material.CHEST, "<aqua>You give · <give></aqua>", values,
                    "<body>These items stay in your inventory until the trade completes.</body>");
            menu.button(7, "take", Material.ENDER_CHEST, "<lime>You receive · <take></lime>", values,
                    "<body>Offered by <player></body>", "<muted>Shift + right click a shulker to see inside.</muted>");
            var mine = offers.values().iterator();
            var theirs = other.offers.values().iterator();
            for (int i = 0; i < 16; i++) {
                int slot = 9 + (i / 4) * 9 + i % 4;
                menu.inventory.setItem(slot, mine.hasNext() ? mine.next().selected() : null);
                menu.inventory.setItem(slot + 5, theirs.hasNext() ? theirs.next().selected() : null);
            }
            if (ready) menu.button(46, "unready", Material.LIME_CONCRETE, "<lime>You are ready</lime>", values,
                    "<body>Click to withdraw your approval.</body>");
            else menu.button(46, "ready", Material.YELLOW_CONCRETE, "<yellow>Ready to trade?</yellow>", values,
                    "<body>Give <give> items · Receive <take> items</body>", "<lime>Click when you have checked both sides.</lime>");
            menu.button(52, other.ready ? "accepted" : "waiting", other.ready ? Material.LIME_CONCRETE : Material.LIGHT_GRAY_CONCRETE,
                    other.ready ? "<lime><player> is ready</lime>" : "<muted>Waiting for <player></muted>", values);
            if (seconds > 0) menu.button(49, "countdown", Material.CLOCK, "<yellow>Trading in <seconds>s</yellow>", values,
                    "<red>Click to cancel.</red>");
            else menu.button(49, "cancel", Material.BARRIER, "<red>Cancel trade</red>", Map.of(),
                    "<muted>Closing this chest also cancels.</muted>");
        }
    }

    private final class Deal {
        final Side a, b;
        final long revision = configs.revision();
        final long expiry = System.nanoTime() + config().getInt("timeout-seconds", 180) * 1_000_000_000L;
        int remaining;
        boolean ended;
        Deal(Player left, Player right) { a = new Side(left, right); b = new Side(right, left); }

        synchronized void open() {
            try {
                draw();
                a.menu.show(e -> click(a,e), this::cancel);
                if (!ended && a.menu.current()) b.menu.show(e -> click(b,e), this::cancel);
                if (!valid()) cancel();
                else schedule();
            } catch (RuntimeException error) { cancel(); throw error; }
        }

        void schedule() { scheduler.runLaterEntity(a.player, this::tick, this::cancel, 20); }

        boolean valid() {
            return !ended && configs.revision() == revision && System.nanoTime() < expiry
                    && access.owns(a.player) && access.owns(b.player) && a.menu.current() && b.menu.current()
                    && access.current(a.player,a.session) && access.current(b.player,b.session) && pair(a.player,b.player);
        }

        synchronized void click(Side side, InventoryClickEvent event) {
            if (!valid()) { cancel(); return; }
            int slot = event.getRawSlot();
            Side other = side == a ? b : a;
            if (side.inspecting != null) {
                if (slot == 49) { side.inspecting = null; draw(); }
                return;
            }
            if (slot == 49) { cancel(); return; }
            if (event.getClick() == ClickType.SHIFT_RIGHT && slot >= 9 && slot < 45) {
                if (side.inspect(other,slot)) {
                    a.ready = b.ready = false;
                    remaining = 0;
                    draw();
                }
                return;
            }
            if (slot == 46) {
                if (other.inspecting != null) { tell(side.player,"Your partner is inspecting a shulker."); return; }
                if (a.offers.isEmpty() && b.offers.isEmpty()) { tell(side.player, "Add an item first."); return; }
                side.ready = !side.ready;
            } else if (side.change(event)) {
                other.inspecting = null;
                a.ready = b.ready = false;
            } else return;
            remaining = a.ready && b.ready ? config().getInt("confirmation-seconds", 4) : 0;
            if (remaining > 0) readyAt = System.nanoTime();
            draw();
        }

        long readyAt;
        void draw() { a.draw(b, remaining); b.draw(a, remaining); }

        synchronized void tick() {
            if (!valid()) { cancel(); return; }
            if (remaining > 0) {
                remaining = config().getInt("confirmation-seconds", 4) - (int)((System.nanoTime() - readyAt) / 1_000_000_000L);
                if (remaining <= 0) { commit(); return; }
                draw();
            }
            schedule();
        }

        private void commit() {
            var left = a.player.getInventory();
            var right = b.player.getInventory();
            var plan = TradePlan.plan(InventoryAccess.copy(left,36),a.offers,left.getMaxStackSize(),
                    InventoryAccess.copy(right,36),b.offers,right.getMaxStackSize());
            if (plan.isEmpty()) { end(false,"Items changed or there is not enough space. Nothing traded."); return; }
            var swap = plan.get();
            try {
                InventoryAccess.replace(left, swap.left().after());
                InventoryAccess.replace(right, swap.right().after());
            } catch (RuntimeException failed) {
                try { InventoryAccess.replace(left, swap.left().before()); } catch (RuntimeException rollback) { failed.addSuppressed(rollback); }
                try { InventoryAccess.replace(right, swap.right().before()); } catch (RuntimeException rollback) { failed.addSuppressed(rollback); }
                log.log(Level.SEVERE,"Trade write failed for " + a.player.getUniqueId() + " and " + b.player.getUniqueId(),failed);
                end(false,"Trade failed. Please check your items and contact staff.");
                return;
            }
            log.info("Trade completed " + a.player.getUniqueId() + " gave " + summary(a) + " to "
                    + b.player.getUniqueId() + " for " + summary(b));
            end(true,"");
        }

        String summary(Side side) {
            return side.offers.values().stream().map(o -> o.quantity() + "x " + o.original().getType().name()).toList().toString();
        }
        void cancel() { end(false,"Trade cancelled. Your items stayed in your inventory."); }
        synchronized void end(boolean success, String reason) {
            if (ended) return;
            ended = true;
            for (Side side : List.of(a,b)) {
                deals.remove(side.player.getUniqueId(), this);
                var other = side == a ? b : a;
                scheduler.runEntity(side.player, () -> {
                    if (side.menu.current()) side.player.closeInventory();
                    if (success) {
                        messages.sendRaw(side.player,"<lime>Trade complete with <player>.</lime> <body>Gave <give> · Received <take></body>",
                                Map.of("player",other.player.getName(),"give",side.quantity(),"take",other.quantity()));
                        messages.sound(side.player,"success",0.65f,1.3f);
                    } else tell(side.player, reason);
                }, () -> {});
            }
        }
    }

    private void cancel(Player p) {
        Deal active = deals.get(p.getUniqueId());
        if (active != null) active.cancel();
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void damage(EntityDamageEvent e) { if (e.getEntity() instanceof Player p && e.getFinalDamage() > 0) cancel(p); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent e) { cancel(e.getPlayer()); }
    @EventHandler public void death(PlayerDeathEvent e) { cancel(e.getEntity()); }
    @EventHandler public void quit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        cancel(p);
        outgoing.values().removeIf(r -> r.from == p || r.to == p);
        muted.remove(p.getUniqueId());
        cooldown.remove(p.getUniqueId());
    }
    @Override public void close() {
        closed = true;
        outgoing.clear();
        List.copyOf(deals.values()).forEach(Deal::cancel);
    }
}
