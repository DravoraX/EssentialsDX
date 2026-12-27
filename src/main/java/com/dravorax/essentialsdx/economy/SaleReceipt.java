package com.dravorax.essentialsdx.economy;

import java.util.Optional;
import java.util.UUID;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

/** Native player PDC is saved in the same Minecraft snapshot as inventory, not a separate plugin file. */
final class SaleReceipt {
    static final String IDENTIFIER = "sale_inventory_checkpoint_v1";
    private static final NamespacedKey KEY = new NamespacedKey("essentialsdx", IDENTIFIER);

    private SaleReceipt() { }

    /** A live marker identifies the receipt to check on disk. */
    static Optional<UUID> read(Player player) {
        try {
            String value = player.getPersistentDataContainer().get(KEY, PersistentDataType.STRING);
            if (value == null) return Optional.empty();
            UUID id = UUID.fromString(value);
            return id.toString().equals(value) ? Optional.of(id) : Optional.empty();
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }
}
