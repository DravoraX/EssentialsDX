package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Registry;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

public final class ItemCommands {
    private static final String CONFIG = "modules/items/config.yml";
    private static final NamespacedKey BOOK_TITLE = NamespacedKey.fromString("essentialsdx:book_draft_title");
    private static final NamespacedKey BOOK_AUTHOR = NamespacedKey.fromString("essentialsdx:book_draft_author");
    private final ConfigurationManager configurations;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final OfflinePlayerLookup playerLookup;
    private final Predicate<Player> canMutate;

    public ItemCommands(final ConfigurationManager configurations, final PlatformScheduler scheduler,
                        final MessageService messages) {
        this(configurations, scheduler, messages, player -> true);
    }

    /** The authority predicate must be safe to read from either player's owner thread. */
    public ItemCommands(final ConfigurationManager configurations, final PlatformScheduler scheduler,
                        final MessageService messages, final Predicate<Player> canMutate) {
        this.configurations = configurations;
        this.scheduler = scheduler;
        this.messages = messages;
        this.canMutate = Objects.requireNonNull(canMutate, "canMutate");
        this.playerLookup = new OfflinePlayerLookup(scheduler, configurations, messages);
    }

    public boolean give(final CommandContext context) {
        if (context.sender() instanceof Player actor && !canMutate.test(actor)) {
            messages.send(actor, "error.action-recheck");
            return true;
        }
        if (context.arguments().length < 2 || context.arguments().length > 3) {
            usage(context, "/give <player> <item> [amount]");
            return true;
        }
        final Player target = Bukkit.getPlayerExact(context.argument(0));
        if (target == null) {
            messages.send(context.sender(), "error.player-not-found", Map.of("player", context.argument(0)));
            return true;
        }
        final Material material = itemMaterial(context.argument(1));
        final int amount = parseAmount(context.argument(2), 1);
        if (material == null || amount < 1 || amount > maximumGive()) {
            messages.send(context.sender(), "items.invalid-item");
            return true;
        }
        final long revision = configurations.revision();
        AuthorizedTargetAction.dispatchWithPermission(scheduler, context.sender(), target, "essentialsdx.command.give", () -> {
            var config = configurations.file(CONFIG);
            return configurations.revision() == revision && config.getBoolean("enabled", true)
                    && config.getBoolean("commands.give", true) && canMutate.test(target)
                    && (!(context.sender() instanceof Player actor) || canMutate.test(actor));
        }, () -> {
            giveStacks(target, material, amount);
            respond(context, "items.given", Map.of(
                    "amount", amount, "item", readable(material), "player", target.getName()));
        }, () -> messages.send(context.sender(), "error.action-recheck"));
        return true;
    }

    public boolean item(final CommandContext context) {
        final Optional<Player> player = writablePlayer(context);
        if (player.isEmpty()) {
            return true;
        }
        if (context.arguments().length < 1 || context.arguments().length > 2) {
            usage(context, "/item <item> [amount]");
            return true;
        }
        final Material material = itemMaterial(context.argument(0));
        final int amount = parseAmount(context.argument(1), 1);
        if (material == null || amount < 1 || amount > maximumGive()) {
            messages.send(context.sender(), "items.invalid-item");
            return true;
        }
        giveStacks(player.get(), material, amount);
        messages.send(context.sender(), "items.received", Map.of("amount", amount, "item", readable(material)));
        return true;
    }

    public boolean more(final CommandContext context) {
        final Optional<Player> player = writablePlayer(context);
        if (player.isEmpty()) {
            return true;
        }
        final ItemStack held = player.get().getInventory().getItemInMainHand();
        if (held.getType() == Material.AIR) {
            messages.send(context.sender(), "items.hold-item");
            return true;
        }
        final int amount = parseAmount(context.argument(0), held.getMaxStackSize());
        if (amount < 1 || amount > held.getMaxStackSize()) {
            usage(context, "/more [1-" + held.getMaxStackSize() + "]");
            return true;
        }
        held.setAmount(amount);
        messages.send(context.sender(), "items.more", Map.of("amount", amount));
        return true;
    }

    public boolean hat(final CommandContext context) {
        final Optional<Player> player = writablePlayer(context);
        if (player.isEmpty()) {
            return true;
        }
        final ItemStack hand = player.get().getInventory().getItemInMainHand();
        final ItemStack helmet = player.get().getInventory().getHelmet();
        if (hand.getType() == Material.AIR && (helmet == null || helmet.getType() == Material.AIR)) {
            messages.send(context.sender(), "items.hold-item");
            return true;
        }
        player.get().getInventory().setHelmet(hand.getType() == Material.AIR ? null : hand.clone());
        player.get().getInventory().setItemInMainHand(helmet == null ? new ItemStack(Material.AIR) : helmet);
        messages.send(context.sender(), "items.hat");
        return true;
    }

    public boolean repair(final CommandContext context) {
        final Optional<Player> player = writablePlayer(context);
        if (player.isEmpty()) {
            return true;
        }
        final boolean all = context.argument(0).equalsIgnoreCase("all");
        if (all && (!configurations.file(CONFIG).getBoolean("allow-repair-all", true)
                || !context.sender().hasPermission("essentialsdx.command.repair.all"))) {
            messages.send(context.sender(), "error.no-permission");
            return true;
        }
        int repaired = 0;
        if (all) {
            for (final ItemStack stack : player.get().getInventory().getContents()) {
                if (repair(stack)) {
                    repaired++;
                }
            }
        } else if (repair(player.get().getInventory().getItemInMainHand())) {
            repaired = 1;
        }
        messages.send(context.sender(), repaired == 0 ? "items.nothing-repaired" : "items.repaired",
                Map.of("amount", repaired));
        return true;
    }

    public boolean enchant(final CommandContext context) {
        final Optional<Player> player = writablePlayer(context);
        if (player.isEmpty()) {
            return true;
        }
        if (context.arguments().length < 1 || context.arguments().length > 2) {
            usage(context, "/enchant <enchantment> [level]");
            return true;
        }
        final Enchantment enchantment = enchantment(context.argument(0));
        final int level = parseAmount(context.argument(1), 1);
        final ItemStack held = player.get().getInventory().getItemInMainHand();
        if (enchantment == null || level < 1 || held.getType() == Material.AIR) {
            messages.send(context.sender(), "items.invalid-enchantment");
            return true;
        }
        final boolean unsafe = configurations.file(CONFIG).getBoolean("allow-unsafe-enchantments", false)
                && context.sender().hasPermission("essentialsdx.command.enchant.unsafe");
        if (!unsafe && !safeEnchantment(held, enchantment, level)) {
            messages.send(context.sender(), "items.unsafe-enchantment");
            return true;
        }
        held.addUnsafeEnchantment(enchantment, level);
        messages.send(context.sender(), "items.enchanted", Map.of(
                "enchantment", enchantmentName(enchantment), "level", level));
        return true;
    }

    public boolean unenchant(final CommandContext context) {
        final Optional<Player> player = writablePlayer(context);
        if (player.isEmpty()) {
            return true;
        }
        final ItemStack held = player.get().getInventory().getItemInMainHand();
        if (held.getType() == Material.AIR || held.getEnchantments().isEmpty()) {
            messages.send(context.sender(), "items.invalid-enchantment");
            return true;
        }
        if (context.arguments().length == 0 || context.argument(0).equalsIgnoreCase("all")) {
            new ArrayList<>(held.getEnchantments().keySet()).forEach(held::removeEnchantment);
        } else {
            final Enchantment enchantment = enchantment(context.argument(0));
            if (enchantment == null || held.removeEnchantment(enchantment) == 0) {
                messages.send(context.sender(), "items.invalid-enchantment");
                return true;
            }
        }
        messages.send(context.sender(), "items.unenchanted");
        return true;
    }

    public boolean itemName(final CommandContext context) {
        final Optional<Player> player = writablePlayer(context);
        if (player.isEmpty()) {
            return true;
        }
        final ItemStack held = player.get().getInventory().getItemInMainHand();
        if (held.getType() == Material.AIR) {
            messages.send(context.sender(), "items.hold-item");
            return true;
        }
        final String input = context.joinedFrom(0);
        final ItemMeta meta = held.getItemMeta();
        if (input.isBlank() || input.equalsIgnoreCase("clear")) {
            meta.setDisplayName(null);
        } else {
            if (input.length() > configurations.file(CONFIG).getInt("maximum-name-length", 96)) {
                messages.send(context.sender(), "items.text-too-long");
                return true;
            }
            meta.setDisplayName(messages.legacyUserInput(input,
                    context.sender().hasPermission("essentialsdx.format.items")));
        }
        held.setItemMeta(meta);
        messages.send(context.sender(), "items.renamed");
        return true;
    }

    public boolean lore(final CommandContext context) {
        final Optional<Player> player = writablePlayer(context);
        if (player.isEmpty()) {
            return true;
        }
        final ItemStack held = player.get().getInventory().getItemInMainHand();
        if (held.getType() == Material.AIR || context.arguments().length == 0) {
            usage(context, "/lore <add|set|remove|clear> ...");
            return true;
        }
        final ItemMeta meta = held.getItemMeta();
        final List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
        final String action = context.lowerArgument(0);
        if (action.equals("clear")) {
            lore.clear();
        } else if (action.equals("add") && context.arguments().length >= 2) {
            if (lore.size() >= configurations.file(CONFIG).getInt("maximum-lore-lines", 20)) {
                messages.send(context.sender(), "items.too-many-lore-lines");
                return true;
            }
            lore.add(formatLore(context, context.joinedFrom(1)));
        } else if (action.equals("set") && context.arguments().length >= 3) {
            final int line = parseAmount(context.argument(1), -1) - 1;
            if (line < 0 || line >= lore.size()) {
                messages.send(context.sender(), "items.invalid-lore-line");
                return true;
            }
            lore.set(line, formatLore(context, context.joinedFrom(2)));
        } else if (action.equals("remove") && context.arguments().length == 2) {
            final int line = parseAmount(context.argument(1), -1) - 1;
            if (line < 0 || line >= lore.size()) {
                messages.send(context.sender(), "items.invalid-lore-line");
                return true;
            }
            lore.remove(line);
        } else {
            usage(context, "/lore <add <text>|set <line> <text>|remove <line>|clear>");
            return true;
        }
        meta.setLore(lore.isEmpty() ? null : lore);
        held.setItemMeta(meta);
        messages.send(context.sender(), "items.lore-updated");
        return true;
    }

    public boolean book(final CommandContext context) {
        final Optional<Player> player = writablePlayer(context);
        if (player.isEmpty()) {
            return true;
        }
        final ItemStack held = player.get().getInventory().getItemInMainHand();
        if (!(held.getItemMeta() instanceof BookMeta) || context.arguments().length == 0) {
            usage(context, "/book <title|author|sign|unsign> [text]");
            return true;
        }
        final ItemStack edited = held.clone();
        BookMeta meta = (BookMeta) edited.getItemMeta();
        switch (context.lowerArgument(0)) {
            case "title" -> {
                final String title = context.joinedFrom(1);
                if (!validBookText(title, 32)) {
                    messages.send(context.sender(), "items.book-invalid-title");
                    return true;
                }
                if (edited.getType() == Material.WRITABLE_BOOK) {
                    meta.getPersistentDataContainer().set(BOOK_TITLE, org.bukkit.persistence.PersistentDataType.STRING, title);
                } else if (!meta.setTitle(title)) {
                    messages.send(context.sender(), "items.book-invalid-title");
                    return true;
                }
            }
            case "author" -> {
                final String author = context.joinedFrom(1);
                if (!validBookText(author, 64)) {
                    messages.send(context.sender(), "items.book-invalid-author");
                    return true;
                }
                if (edited.getType() == Material.WRITABLE_BOOK)
                    meta.getPersistentDataContainer().set(BOOK_AUTHOR, org.bukkit.persistence.PersistentDataType.STRING, author);
                else meta.setAuthor(author);
            }
            case "sign" -> {
                final String title = meta.getPersistentDataContainer().getOrDefault(BOOK_TITLE,
                        org.bukkit.persistence.PersistentDataType.STRING, meta.hasTitle() ? meta.getTitle() : "");
                if (edited.getType() != Material.WRITABLE_BOOK || !validBookText(title, 32)) {
                    messages.send(context.sender(), "items.book-needs-title");
                    return true;
                }
                if (edited.getAmount() != 1) {
                    messages.send(context.sender(), "items.book-single");
                    return true;
                }
                final String author = meta.getPersistentDataContainer().getOrDefault(BOOK_AUTHOR,
                        org.bukkit.persistence.PersistentDataType.STRING, meta.hasAuthor() ? meta.getAuthor() : player.get().getName());
                // Writable and signed books have different native metadata classes.
                // The item factory translates the pages and retains shared metadata.
                meta = (BookMeta) Bukkit.getItemFactory().asMetaFor(meta, Material.WRITTEN_BOOK);
                edited.setType(Material.WRITTEN_BOOK);
                if (!meta.setTitle(title)) {
                    messages.send(context.sender(), "items.book-invalid-title");
                    return true;
                }
                meta.setAuthor(author);
                meta.getPersistentDataContainer().remove(BOOK_TITLE);
                meta.getPersistentDataContainer().remove(BOOK_AUTHOR);
            }
            case "unsign" -> {
                if (edited.getAmount() != 1) {
                    messages.send(context.sender(), "items.book-single");
                    return true;
                }
                if (meta.hasTitle()) meta.getPersistentDataContainer().set(BOOK_TITLE,
                        org.bukkit.persistence.PersistentDataType.STRING, meta.getTitle());
                if (meta.hasAuthor()) meta.getPersistentDataContainer().set(BOOK_AUTHOR,
                        org.bukkit.persistence.PersistentDataType.STRING, meta.getAuthor());
                meta = (BookMeta) Bukkit.getItemFactory().asMetaFor(meta, Material.WRITABLE_BOOK);
                edited.setType(Material.WRITABLE_BOOK);
            }
            default -> {
                usage(context, "/book <title|author|sign|unsign> [text]");
                return true;
            }
        }
        if (!edited.setItemMeta(meta)) throw new IllegalStateException("Book metadata update failed");
        player.get().getInventory().setItemInMainHand(edited);
        messages.send(context.sender(), "items.book-updated");
        return true;
    }

    private static boolean validBookText(final String text, final int maximum) {
        return text != null && !text.isBlank() && text.length() <= maximum
                && text.codePoints().noneMatch(Character::isISOControl);
    }

    public boolean skull(final CommandContext context) {
        final Optional<Player> player = writablePlayer(context);
        if (player.isEmpty()) {
            return true;
        }
        final String ownerName = context.arguments().length == 0 ? player.get().getName() : context.argument(0);
        playerLookup.resolve(context, ownerName, "items", "skull", "essentialsdx.command.skull", false, owner -> {
            final Player recipient = player.get();
            if (!canMutate.test(recipient)) {
                messages.send(recipient, "error.action-recheck");
                return;
            }
            final ItemStack skull = new ItemStack(Material.PLAYER_HEAD);
            final SkullMeta meta = (SkullMeta) skull.getItemMeta();
            meta.setOwningPlayer(owner);
            skull.setItemMeta(meta);
            recipient.getInventory().addItem(skull).values()
                    .forEach(leftover -> recipient.getWorld().dropItemNaturally(recipient.getLocation(), leftover));
            messages.send(recipient, "items.skull", Map.of("player", ownerName));
        });
        return true;
    }

    private Optional<Player> writablePlayer(final CommandContext context) {
        return context.player().filter(player -> {
            if (canMutate.test(player)) return true;
            messages.send(player, "error.action-recheck");
            return false;
        });
    }

    private void giveStacks(final Player player, final Material material, final int amount) {
        int remaining = amount;
        while (remaining > 0) {
            final int stackAmount = Math.min(remaining, material.getMaxStackSize());
            final ItemStack stack = new ItemStack(material, stackAmount);
            player.getInventory().addItem(stack).values()
                    .forEach(leftover -> player.getWorld().dropItemNaturally(player.getLocation(), leftover));
            remaining -= stackAmount;
        }
    }

    private boolean repair(final ItemStack stack) {
        if (stack == null || stack.getType() == Material.AIR || !(stack.getItemMeta() instanceof Damageable damageable)
                || !damageable.hasDamage()) {
            return false;
        }
        damageable.setDamage(0);
        stack.setItemMeta(damageable);
        return true;
    }

    private String formatLore(final CommandContext context, final String input) {
        final int maximum = configurations.file(CONFIG).getInt("maximum-lore-line-length", 160);
        final String bounded = input.length() > maximum ? input.substring(0, maximum) : input;
        return messages.legacyUserInput(bounded, context.sender().hasPermission("essentialsdx.format.items"));
    }

    private static Enchantment enchantment(final String input) {
        final String normalized = input.toLowerCase(Locale.ROOT).replace(' ', '_');
        final NamespacedKey key = NamespacedKey.fromString(normalized.contains(":") ? normalized : "minecraft:" + normalized);
        return key == null ? null : Registry.ENCHANTMENT.get(key);
    }

    /** Keyed#getKey is available on the minimum supported 1.21.11 forks.
     * Newer Spigot snapshot RegistryAware helpers are absent on older Paper/Folia.
     */
    @SuppressWarnings("deprecation")
    static String enchantmentName(final org.bukkit.Keyed enchantment) {
        return enchantment.getKey().getKey();
    }

    static boolean safeEnchantment(final ItemStack item, final Enchantment enchantment, final int level) {
        if (level < enchantment.getStartLevel() || level > enchantment.getMaxLevel()
                || !enchantment.canEnchantItem(item)) return false;
        return item.getEnchantments().keySet().stream().noneMatch(existing -> !existing.equals(enchantment)
                && (existing.conflictsWith(enchantment) || enchantment.conflictsWith(existing)));
    }

    private static Material itemMaterial(final String input) {
        final Material material = Material.matchMaterial(input);
        return material != null && material.isItem() ? material : null;
    }

    private int maximumGive() {
        return Math.max(1, Math.min(100_000,
                configurations.file(CONFIG).getInt("maximum-give-amount", 2304)));
    }

    private static int parseAmount(final String raw, final int fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw);
        } catch (final NumberFormatException exception) {
            return -1;
        }
    }

    private static String readable(final Material material) {
        final String value = material.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }

    private void usage(final CommandContext context, final String usage) {
        messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", usage));
    }

    private void respond(final CommandContext context, final String key, final Map<String, ?> values) {
        if (context.sender() instanceof Player sender) {
            scheduler.runEntity(sender, () -> messages.send(sender, key, values), () -> { });
        } else {
            scheduler.runGlobal(() -> messages.send(context.sender(), key, values));
        }
    }
}
