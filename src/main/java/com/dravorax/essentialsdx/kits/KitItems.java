package com.dravorax.essentialsdx.kits;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.IntConsumer;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.Damageable;

/** Bukkit item serialization and inventory planning must run on the player's owning thread. */
public final class KitItems {
    public static final int MAX_BYTES = 262144;
    private KitItems() { }

    public static String encode(ItemStack stack) {
        requireStack(stack);
        var yaml = new YamlConfiguration();
        yaml.set("item", stack.clone());
        byte[] bytes = yaml.saveToString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IllegalArgumentException("Item metadata exceeds 256 KiB");
        return Base64.getEncoder().encodeToString(bytes);
    }

    public static ItemStack decode(String encoded) {
        Objects.requireNonNull(encoded, "encoded");
        // Human-readable starter entries; editor saves full Bukkit metadata instead.
        if (encoded.startsWith("material:")) {
            Starter starter = starter(encoded);
            return new ItemStack(starter.material, starter.amount);
        }
        if (encoded.length() > MAX_BYTES * 4 / 3 + 4) throw new IllegalArgumentException("Item metadata too large");
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            if (bytes.length > MAX_BYTES) throw new IllegalArgumentException("Item metadata too large");
            var yaml = new YamlConfiguration();
            yaml.loadFromString(new String(bytes, StandardCharsets.UTF_8));
            ItemStack item = yaml.getItemStack("item");
            requireStack(item);
            return item.clone();
        } catch (org.bukkit.configuration.InvalidConfigurationException failure) {
            throw new IllegalArgumentException("Invalid saved kit item", failure);
        }
    }

    /** Immutable registry metadata only: no ItemStack creation or native item deserialization during reload. */
    public static void validateStarter(String encoded) { starter(encoded); }
    private record Starter(Material material, int amount) { }
    private static Starter starter(String encoded) {
        if (!encoded.startsWith("material:") || encoded.length() > 160) throw new IllegalArgumentException("Invalid material entry");
        String[] parts = encoded.substring(9).split(":", -1);
        if (parts.length < 1 || parts.length > 2) throw new IllegalArgumentException("Invalid material entry");
        Material material = Material.matchMaterial(parts[0]);
        if (material == null || !material.isItem() || material.isAir()) throw new IllegalArgumentException("Unknown kit material");
        int amount = parts.length == 2 ? Integer.parseInt(parts[1]) : 1;
        if (amount < 1 || amount > material.getMaxStackSize()) throw new IllegalArgumentException("Invalid item count");
        return new Starter(material, amount);
    }

    public static Map<Integer, String> capture(PlayerInventory inventory) {
        var captured = new TreeMap<Integer, String>();
        for (int slot = 0; slot <= 40; slot++) {
            ItemStack item = inventory.getItem(slot);
            if (!empty(item)) captured.put(slot, encode(item));
        }
        return Collections.unmodifiableMap(captured);
    }

    /** Paper may expose extra BODY/SADDLE slots in getContents. Only the documented player loadout belongs to kits. */
    public static ItemStack[] snapshot(PlayerInventory inventory) {
        ItemStack[] items = new ItemStack[41];
        for (int slot = 0; slot <= 40; slot++) {
            ItemStack item = inventory.getItem(slot);
            items[slot] = empty(item) ? null : item.clone();
        }
        return items;
    }

    /** Never bulk replace the native inventory: future or platform-specific extra slots must remain untouched. */
    public static void apply(PlayerInventory inventory, Plan plan) {
        ItemStack[] after = plan.after();
        for (int slot = 0; slot <= 40; slot++) {
            ItemStack current = inventory.getItem(slot);
            if (empty(current) && empty(after[slot])) continue;
            if (!Objects.equals(current, after[slot])) inventory.setItem(slot, after[slot]);
        }
    }

    public static boolean empty(ItemStack item) { return item == null || item.getType().isAir() || item.getAmount() <= 0; }

    /** Shared loadout preview and grant capture. Call on the player's owner. */
    public static List<Stack> forTier(ConfigurationManager configs, Player player, KitCatalog.Kit kit, int tier) {
        int bonus = 0;
        int repair = 0;
        var boosts = configs.file(KitCatalog.CONFIG).getConfigurationSection("rank-boosts");
        if (boosts != null) for (String key : boosts.getKeys(false)) {
            String permission = boosts.getString(key + ".permission", "");
            if (!permission.isBlank() && player.hasPermission(permission)) {
                bonus = Math.max(bonus, Math.max(0, Math.min(5, boosts.getInt(key + ".enchantment-bonus", 0))));
                repair = Math.max(repair, Math.max(0, Math.min(100, boosts.getInt(key + ".repair-percent", 0))));
            }
        }
        var result = new ArrayList<Stack>();
        for (var entry : kit.tier(tier).items().entrySet()) {
            result.add(new Stack(entry.getKey(), boost(decode(entry.getValue()), bonus, repair)));
        }
        return List.copyOf(result);
    }

    private static void requireStack(ItemStack item) {
        if (empty(item) || !item.getType().isItem() || item.getMaxStackSize() < 1
                || item.getAmount() > item.getMaxStackSize()) throw new IllegalArgumentException("Invalid kit stack");
    }

    public record Stack(int slot, ItemStack item) {
        public Stack {
            if (slot < 0 || slot > 40) throw new IllegalArgumentException("Invalid slot");
            requireStack(item); item = item.clone();
        }
        @Override public ItemStack item() { return item.clone(); }
    }
    public record Plan(ItemStack[] after, List<Stack> leftovers, int delivered) {
        public Plan { after = copy(after); leftovers = List.copyOf(leftovers); }
        @Override public ItemStack[] after() { return copy(after); }
    }

    private static ItemStack[] copy(ItemStack[] input) {
        return Arrays.stream(input).map(item -> empty(item) ? null : item.clone()).toArray(ItemStack[]::new);
    }

    /** Pure cloned plan. Equipment is never replaced; non-fitting items remain private overflow. */
    public static Plan plan(ItemStack[] before, List<Stack> items, boolean autoEquip) {
        return plan(before, items, autoEquip, ignored -> { });
    }

    /** Reports the remaining count for each input stack in order, even for duplicate preferred slots. */
    public static Plan plan(ItemStack[] before, List<Stack> items, boolean autoEquip, IntConsumer remainder) {
        Objects.requireNonNull(before, "before"); Objects.requireNonNull(items, "items");
        if (before.length != 41) throw new IllegalArgumentException("Expected 41 player inventory slots");
        ItemStack[] after = new ItemStack[41];
        for (int i = 0; i < Math.min(41, before.length); i++) after[i] = empty(before[i]) ? null : before[i].clone();
        var leftovers = new ArrayList<Stack>();
        int delivered = 0;
        for (Stack entry : items) {
            ItemStack stack = entry.item();
            int original = stack.getAmount();
            // Offhand is explicit; armor is inferred from its actual type/component, never an
            // arbitrary saved slot number. An invalid editor slot cannot become an armor bypass.
            int equipment = entry.slot() == 40 ? 40 : armorSlot(stack);
            if (autoEquip && equipment >= 36 && empty(after[equipment])) {
                ItemStack equipped = stack.clone(); equipped.setAmount(equipment == 40 ? stack.getAmount() : 1);
                after[equipment] = equipped;
                stack.setAmount(stack.getAmount() - equipped.getAmount());
            }
            for (int slot = 0; slot < 36 && stack.getAmount() > 0; slot++) {
                if (!empty(after[slot]) && after[slot].isSimilar(stack)) {
                    int move = Math.min(stack.getAmount(), Math.max(0, after[slot].getMaxStackSize() - after[slot].getAmount()));
                    after[slot].setAmount(after[slot].getAmount() + move); stack.setAmount(stack.getAmount() - move);
                }
            }
            for (int slot = 0; slot < 36 && stack.getAmount() > 0; slot++) {
                if (empty(after[slot])) {
                    int move = Math.min(stack.getAmount(), stack.getMaxStackSize());
                    after[slot] = stack.clone(); after[slot].setAmount(move); stack.setAmount(stack.getAmount() - move);
                }
            }
            delivered += original - stack.getAmount();
            remainder.accept(stack.getAmount());
            if (stack.getAmount() > 0) leftovers.add(new Stack(entry.slot(), stack));
        }
        return new Plan(after, List.copyOf(leftovers), delivered);
    }

    private static int armorSlot(ItemStack item) {
        var meta = item.getItemMeta();
        if (meta != null && meta.hasEquippable()) {
            return switch (meta.getEquippable().getSlot()) {
                case FEET -> 36;
                case LEGS -> 37;
                case CHEST -> 38;
                case HEAD -> 39;
                default -> -1;
            };
        }
        Material material = item.getType();
        String name = material.name();
        if (name.endsWith("_BOOTS")) return 36;
        if (name.endsWith("_LEGGINGS")) return 37;
        if (name.endsWith("_CHESTPLATE") || material == Material.ELYTRA) return 38;
        if (name.endsWith("_HELMET") || name.endsWith("_HEAD") || name.endsWith("_SKULL")
                || material == Material.CARVED_PUMPKIN) return 39;
        return -1;
    }

    public static ItemStack boost(ItemStack source, int enchantBonus, int repairPercent) {
        requireStack(source);
        int bonus = Math.max(0, Math.min(5, enchantBonus));
        int repair = Math.max(0, Math.min(100, repairPercent));
        ItemStack item = source.clone();
        if (bonus > 0) item.getEnchantments().forEach((enchant, level) -> {
            // Custom/unsafe enchants are retained exactly, never downgraded or newly amplified.
            if (level > 0 && level < enchant.getMaxLevel() && enchant.canEnchantItem(item))
                item.addEnchantment(enchant, (int) Math.min(enchant.getMaxLevel(), (long) level + bonus));
        });
        if (repair > 0 && item.getItemMeta() instanceof Damageable damage) {
            damage.setDamage((int) Math.max(0L, (long) damage.getDamage() * (100 - repair) / 100)); item.setItemMeta(damage);
        }
        return item;
    }
}
