package com.dravorax.essentialsdx.economy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;

/** One immutable sale price table, shared with the client-side worth display. */
public record SellPricing(Map<String, BigDecimal> unitPrices, int decimals, String symbol,
                          boolean sellingEnabled, boolean protectCustomItems, boolean worthEnabled,
                          String lore) {
    public static final String ECONOMY_FILE = "modules/economy/config.yml";
    public static final String SELL_PRICES_FILE = "modules/economy/sell-prices.yml";
    public static final String WORTH_FILE = "modules/worth/config.yml";
    public static final String DEFAULT_LORE = "Worth: <value>";

    public SellPricing {
        unitPrices = Map.copyOf(unitPrices);
    }

    public static SellPricing disabled() {
        return new SellPricing(Map.of(), 2, "$", false, true, false, DEFAULT_LORE);
    }

    public static SellPricing load(ConfigurationSection economy, ConfigurationSection prices,
                                   ConfigurationSection worth) {
        final var resolved = new HashMap<String, BigDecimal>();
        readPrices(resolved, prices);
        readPrices(resolved, worth);
        final boolean selling = economy.getBoolean("selling.enabled", true)
                && prices.getBoolean("enabled", true)
                && economy.getString("selling.price-source", "ESSENTIALSDX").equalsIgnoreCase("ESSENTIALSDX");

        return new SellPricing(resolved, Math.clamp(economy.getInt("decimal-places", 2), 0, 8),
                economy.getString("symbol", "$"), selling,
                economy.getBoolean("selling.protect-custom-items", true),
                worth.getBoolean("enabled", true),
                worth.getString("lore", DEFAULT_LORE));
    }

    public static BigDecimal parsePrice(String raw) {
        if (raw == null || raw.length() > 128) throw new IllegalArgumentException("Invalid price length");
        final var price = new BigDecimal(raw);
        MoneyAmounts.requireNonNegative(price);
        return price;
    }

    private static void readPrices(Map<String, BigDecimal> resolved, ConfigurationSection file) {
        final var prices = file.getConfigurationSection("prices");
        if (prices == null) return;
        for (String key : prices.getKeys(false)) {
            final Material material = Material.matchMaterial(key, false);
            if (material == null) continue;
            final BigDecimal price = parsePrice(prices.getString(key));
            // A zero-valued Worth entry deliberately removes an inherited price.
            if (price.signum() == 0) resolved.remove(material.name());
            else resolved.put(material.name(), price);
        }
    }

    /** Matches the native sale check. Use Bukkit item metadata on the owning thread. */
    @SuppressWarnings("deprecation")
    public boolean protects(ItemStack stack) {
        return protectCustomItems && stack.hasItemMeta() && !stack.isSimilar(new ItemStack(stack.getType()));
    }

    public BigDecimal unitPrice(String material) {
        if (material.startsWith("minecraft:")) material = material.substring("minecraft:".length());
        return unitPrices.getOrDefault(material.toUpperCase(Locale.ROOT), BigDecimal.ZERO);
    }

    public BigDecimal stackValue(String material, int amount) {
        if (amount <= 0) return BigDecimal.ZERO;
        final BigDecimal unit = unitPrice(material);
        return unit.signum() == 0 ? BigDecimal.ZERO : round(unit.multiply(BigDecimal.valueOf(amount)));
    }

    BigDecimal round(BigDecimal total) {
        final var result = total.setScale(decimals, RoundingMode.DOWN);
        return result.signum() == 0 ? BigDecimal.ZERO : result;
    }

    public String format(BigDecimal value) {
        return symbol + value.setScale(decimals, RoundingMode.DOWN).toPlainString();
    }
}
