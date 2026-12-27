package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;

/** InventoryClickEvent must finish before closing or replacing its inventory view. */
final class MenuTransitions {
    private MenuTransitions() { }

    static java.util.concurrent.CompletableFuture<Boolean> authorized(
            final com.dravorax.essentialsdx.platform.PlatformScheduler scheduler,
            final org.bukkit.entity.Player player, final String... permissions) {
        final var result = new java.util.concurrent.CompletableFuture<Boolean>();
        scheduler.runEntity(player, () -> {
            try {
                result.complete(player.isOnline() && java.util.Arrays.stream(permissions).allMatch(player::hasPermission));
            } catch (final RuntimeException failure) {
                result.completeExceptionally(failure);
            }
        }, () -> result.complete(false));
        return result;
    }

    static void nextTick(final MessageService messages, final PlatformScheduler scheduler, final Player player,
                         final Inventory source, final Runnable action) {
        scheduler.runLaterEntity(player, () -> {
            if (MenuPresentation.currentInventory(messages, player) == source) {
                action.run();
            }
        }, () -> { }, 1L);
    }
}
