package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.menu.PunishMenuController.RegionalApplied;
import com.dravorax.essentialsdx.menu.PunishMenuController.RegionalBackend;
import com.dravorax.essentialsdx.menu.PunishMenuController.RegionalReview;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

class PunishMenuControllerTest {
    private static final String EVIDENCE = "Case reference";
    private static final String PRESET = "example";
    private static final String TARGET_RECORDS = "Records <records>";
    private static final Duration DURATION = Duration.ofMinutes(5);
    private static final int CATEGORY = 19;
    private static final int REASON = 10;
    private static final int APPLY = 30;

    @Test void reviewAndExplicitConfirmationRunOnActorAndReceiptSurvivesTargetLeaving() {
        try (var f = new Fixture()) {
            f.open();
            verify(f.backend).count(f.staff, f.target);
            verify(f.backend, never()).review(any(), any(), anyString(), anyString());
            f.targetTasks.removeFirst().run();
            assertTrue(f.staffTasks.isEmpty());
            f.count.complete(4);
            f.drain();
            verify(f.messages).menuLegacy(eq(TARGET_RECORDS), argThat(values -> values.get("records").equals(4)));

            f.click(CATEGORY);
            f.drain();
            f.click(REASON);
            f.drain();
            verify(f.backend).review(f.staff, f.target, PRESET, EVIDENCE);
            verify(f.backend, never()).submit(any(), any(), anyString(), anyString(), any());
            f.review.complete(f.reviewResult());
            f.drain();

            f.click(APPLY);
            f.click(APPLY);
            f.drain();
            verify(f.backend).submit(f.staff, f.target, PRESET, EVIDENCE, f.capability);
            verify(f.messages, never()).send(eq(f.staff), eq("moderation.applied"), anyMap());
            f.pair = null;
            f.saved.complete(new RegionalApplied(PunishmentType.TEMP_MUTE, DURATION));
            f.drain();
            verify(f.messages).send(eq(f.staff), eq("moderation.applied"), argThat(values -> values.get("player").equals("Target")));
        }
    }

    @Test void lateReviewCannotReopenAfterStaffClosesLoadingView() {
        try (var f = new Fixture()) {
            f.beginReview();
            f.staff.closeInventory();
            int shown = f.shown;
            f.review.complete(f.reviewResult());
            f.drain();

            assertEquals(shown, f.shown);
            verify(f.backend, never()).submit(any(), any(), anyString(), anyString(), any());
        }
    }

    @Test void uncertainSubmitUsesAnUnconfirmedReceiptAndKeepsBackendDetailsPrivate() {
        try (var f = new Fixture()) {
            f.beginReview();
            f.review.complete(f.reviewResult());
            f.drain();
            f.click(APPLY);
            f.drain();
            f.saved.completeExceptionally(new IllegalStateException("Backend-only detail"));
            f.drain();

            verify(f.messages).sendRaw(eq(f.staff), contains("Check /history"));
            verify(f.messages, never()).sendRaw(eq(f.staff), contains("Backend-only detail"));
            verify(f.messages, never()).send(eq(f.staff), eq("moderation.denied"), anyMap());
        }
    }

    @Test void rechecksAuthorityAfterReviewAndBeforeSubmitting() {
        try (var f = new Fixture()) {
            f.beginReview();
            int shown = f.shown;
            f.pair = new Object();
            f.review.complete(f.reviewResult());
            f.drain();
            assertEquals(shown, f.shown);
            verify(f.messages).send(f.staff, "error.action-recheck");
            verify(f.backend, never()).submit(any(), any(), anyString(), anyString(), any());
        }
        try (var f = new Fixture()) {
            f.beginReview();
            f.review.complete(f.reviewResult());
            f.drain();
            f.canApply = false;
            f.click(APPLY);
            f.drain();
            verify(f.messages).send(f.staff, "error.no-permission");
            verify(f.backend, never()).submit(any(), any(), anyString(), anyString(), any());
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final MessageService messages = mock(MessageService.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final RegionalBackend backend = mock(RegionalBackend.class);
        final Player staff = mock(Player.class);
        final Player target = mock(Player.class);
        final InventoryView view = mock(InventoryView.class);
        final UUID staffId = UUID.randomUUID();
        final UUID targetId = UUID.randomUUID();
        final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        final MockedStatic<Material> materials = mockStatic(Material.class);
        final MockedConstruction<ItemStack> stacks = mockConstruction(ItemStack.class,
                (stack, context) -> when(stack.getItemMeta()).thenReturn(mock(ItemMeta.class)));
        final ArrayDeque<Runnable> staffTasks = new ArrayDeque<>();
        final ArrayDeque<Runnable> targetTasks = new ArrayDeque<>();
        final CompletableFuture<Integer> count = new CompletableFuture<>();
        final CompletableFuture<RegionalReview> review = new CompletableFuture<>();
        final CompletableFuture<RegionalApplied> saved = new CompletableFuture<>();
        final Object capability = new Object();
        final Object actor = new Object();
        final PunishMenuController menu = new PunishMenuController(configs, messages, backend, scheduler);
        Object pair = new Object();
        boolean canApply = true;
        int shown;

        Fixture() {
            var configFile = new YamlConfiguration();
            configFile.set("punishments." + PRESET + ".category", "CHAT");
            configFile.set("punishments." + PRESET + ".type", "TEMP_MUTE");
            configFile.set("punishments." + PRESET + ".duration", "5m");
            var menuFile = new YamlConfiguration();
            menuFile.set("categories.CHAT.enabled", true);
            menuFile.set("reason-slots", List.of(REASON));
            menuFile.set("target-lore", List.of(TARGET_RECORDS));
            when(configs.file("modules/moderation/config.yml")).thenReturn(configFile);
            when(configs.file("modules/moderation/punish-menu.yml")).thenReturn(menuFile);
            when(backend.supports(PunishmentType.TEMP_MUTE)).thenReturn(true);
            when(backend.actorAuthority(staff)).thenReturn(actor);
            when(backend.authority(staff, target)).thenAnswer(call -> pair);
            when(backend.count(staff, target)).thenReturn(count);
            when(backend.review(staff, target, PRESET, EVIDENCE)).thenReturn(review);
            when(backend.submit(staff, target, PRESET, EVIDENCE, capability)).thenReturn(saved);

            when(staff.getName()).thenReturn("Staff");
            when(staff.getUniqueId()).thenReturn(staffId);
            when(staff.isOnline()).thenReturn(true);
            when(staff.hasPermission("essentialsdx.command.punish")).thenReturn(true);
            when(staff.hasPermission("essentialsdx.punish.action.temp_mute")).thenAnswer(call -> canApply);
            when(target.getName()).thenReturn("Target");
            when(target.getUniqueId()).thenReturn(targetId);
            when(target.isOnline()).thenReturn(true);
            when(staff.getOpenInventory()).thenReturn(view);
            when(view.getTopInventory()).thenReturn(mock(Inventory.class));
            when(staff.openInventory(any(Inventory.class))).thenAnswer(call -> {
                when(view.getTopInventory()).thenReturn(call.getArgument(0));
                shown++;
                return view;
            });
            doAnswer(call -> {
                when(view.getTopInventory()).thenReturn(mock(Inventory.class));
                return null;
            }).when(staff).closeInventory();
            when(messages.menuLegacy(anyString(), anyMap())).thenAnswer(call -> call.getArgument(0));

            var icon = mock(Material.class);
            when(icon.isItem()).thenReturn(true);
            materials.when(() -> Material.matchMaterial(anyString())).thenReturn(icon);
            bukkit.when(() -> Bukkit.getPlayer(staffId)).thenReturn(staff);
            bukkit.when(() -> Bukkit.getPlayer(targetId)).thenReturn(target);
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), anyInt(), anyString())).thenAnswer(call -> {
                var inventory = mock(Inventory.class);
                when(inventory.getHolder()).thenReturn(call.getArgument(0));
                when(inventory.getSize()).thenReturn(call.getArgument(1));
                return inventory;
            });
            doAnswer(call -> { staffTasks.add(call.getArgument(1)); return null; })
                    .when(scheduler).runEntity(eq(staff), any(), any());
            doAnswer(call -> { staffTasks.add(call.getArgument(1)); return null; })
                    .when(scheduler).runLaterEntity(eq(staff), any(), any(), eq(1L));
            doAnswer(call -> { targetTasks.add(call.getArgument(1)); return null; })
                    .when(scheduler).runEntity(eq(target), any(), any());
        }

        void open() { menu.open(staff, target, EVIDENCE); }

        void click(int slot) {
            var clicked = mock(InventoryClickEvent.class);
            when(clicked.getView()).thenReturn(view);
            when(clicked.getWhoClicked()).thenReturn(staff);
            when(clicked.getRawSlot()).thenReturn(slot);
            menu.onClick(clicked);
            verify(clicked).setCancelled(true);
        }

        void beginReview() {
            open();
            count.complete(4);
            targetTasks.removeFirst().run();
            drain();
            click(CATEGORY);
            drain();
            click(REASON);
            drain();
        }

        void drain() {
            while (!staffTasks.isEmpty()) staffTasks.removeFirst().run();
        }

        RegionalReview reviewResult() { return new RegionalReview(PunishmentType.TEMP_MUTE, DURATION, 1, capability); }

        @Override public void close() {
            stacks.close();
            materials.close();
            bukkit.close();
        }
    }
}
