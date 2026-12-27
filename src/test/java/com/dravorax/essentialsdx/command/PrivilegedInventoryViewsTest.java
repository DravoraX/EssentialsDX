package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.function.Supplier;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class PrivilegedInventoryViewsTest {
    @Test void revokedBaseOthersAndModuleBlockEveryClickGestureBeforeNativeTransfer() {
        for (String command : List.of("invsee", "enderchest")) {
            for (String restriction : List.of("base", "others", "module", "command", "offline")) {
                var h = new Harness(command); h.open();
                switch (restriction) {
                    case "base" -> when(h.viewer.hasPermission("essentialsdx.command." + command)).thenReturn(false);
                    case "others" -> when(h.viewer.hasPermission("essentialsdx.command." + command + ".others")).thenReturn(false);
                    case "module" -> h.file.set("enabled", false);
                    case "command" -> h.file.set("commands." + command, false);
                    case "offline" -> when(h.target.isOnline()).thenReturn(false);
                }
                for (ClickType gesture : List.of(ClickType.LEFT, ClickType.SHIFT_LEFT, ClickType.NUMBER_KEY, ClickType.DOUBLE_CLICK, ClickType.DROP)) {
                    var click = mock(InventoryClickEvent.class); when(click.getWhoClicked()).thenReturn(h.viewer);
                    when(click.getView()).thenReturn(h.view); when(click.getClick()).thenReturn(gesture);
                    h.views.click(click); verify(click).setCancelled(true);
                }
                h.drain(); verify(h.viewer, times(1)).closeInventory();
            }
        }
    }
    @Test void revokedDragIsCancelledAndCloseOnlyAffectsTheReviewedView() {
        var h = new Harness("enderchest"); h.open(); when(h.viewer.hasPermission(anyString())).thenReturn(false);
        var drag = mock(InventoryDragEvent.class); when(drag.getWhoClicked()).thenReturn(h.viewer); when(drag.getView()).thenReturn(h.view);
        h.views.drag(drag); verify(drag).setCancelled(true);
        when(h.view.getTopInventory()).thenReturn(mock(Inventory.class)); h.drain();
        verify(h.viewer, never()).closeInventory();
    }
    @Test void authorizedTransfersContinueAndPollingClosesIdleRevokedViews() {
        var h = new Harness("invsee"); h.open();
        var click = mock(InventoryClickEvent.class); when(click.getWhoClicked()).thenReturn(h.viewer); when(click.getView()).thenReturn(h.view);
        h.views.click(click); verify(click, never()).setCancelled(true);
        h.views.start(); ArgumentCaptor<Runnable> tick = ArgumentCaptor.captor();
        verify(h.scheduler).runGlobalAtFixedRate(tick.capture(), eq(20L), eq(20L));
        when(h.viewer.hasPermission(anyString())).thenReturn(false); tick.getValue().run(); h.drain();
        verify(h.viewer).closeInventory();
    }
    @Test void closedViewsAreNotKeptAndFoliaNeverAdmitsCrossPlayerViews() {
        var h = new Harness("invsee"); when(h.scheduler.isFolia()).thenReturn(true); h.open();
        verify(h.viewer, never()).openInventory(any(Inventory.class));
        h.views.start(); verify(h.scheduler, never()).runGlobalAtFixedRate(any(), anyLong(), anyLong());
    }

    @Test void regionalViewDoesNotReadInventoryWithoutBothLeases() {
        var h = new Harness("invsee", true);
        h.leases.remove(h.target);
        @SuppressWarnings("unchecked") Supplier<Inventory> source = mock(Supplier.class);
        h.views.open(h.viewer, h.target, source, h.command);
        verifyNoInteractions(source);
        verify(h.viewer, never()).openInventory(any(Inventory.class));
    }

    @Test void changingEitherLeaseBlocksGesturesUntilTheViewerOwnerClosesTheView() {
        for (boolean changeViewer : List.of(false, true)) {
            var h = new Harness("invsee", true);
            h.open();
            h.leases.put(changeViewer ? h.viewer : h.target, new Object());
            var click = mock(InventoryClickEvent.class);
            when(click.getWhoClicked()).thenReturn(h.viewer);
            when(click.getView()).thenReturn(h.view);
            h.views.click(click);
            verify(click).setCancelled(true);
            verify(h.viewer, never()).closeInventory();
            h.drain();
            verify(h.viewer).closeInventory();
        }
    }

    @Test void handoffBlocksEveryGestureEvenWhenTheFirstCloseCouldNotBeScheduled() {
        var h = new Harness("enderchest", true);
        h.open();
        doAnswer(call -> { ((Runnable) call.getArgument(2)).run(); return null; })
                .when(h.scheduler).runLaterEntity(eq(h.viewer), any(), any(), eq(1L));
        h.views.retire(h.target.getUniqueId());
        var drag = mock(InventoryDragEvent.class);
        when(drag.getWhoClicked()).thenReturn(h.viewer);
        when(drag.getView()).thenReturn(h.view);
        h.views.drag(drag);
        verify(drag).setCancelled(true);
        verify(h.viewer, never()).closeInventory();
    }

    @Test void foliaChecksIdleRegionalSelfViewsOnTheirOwnerAndClosesAfterTransfer() {
        var h = new Harness("enderchest", true);
        when(h.scheduler.isFolia()).thenReturn(true);
        h.views.open(h.viewer, h.viewer, h.inventory, h.command);
        h.views.start();
        ArgumentCaptor<Runnable> tick = ArgumentCaptor.captor();
        verify(h.scheduler).runGlobalAtFixedRate(tick.capture(), eq(20L), eq(20L));
        h.leases.remove(h.viewer);
        clearInvocations(h.viewer);
        tick.getValue().run();
        verifyNoInteractions(h.viewer);
        ArgumentCaptor<Runnable> ownerTask = ArgumentCaptor.captor();
        verify(h.scheduler).runEntity(eq(h.viewer), ownerTask.capture(), any());
        ownerTask.getValue().run();
        h.drain();
        verify(h.viewer).closeInventory();
    }

    private static class Harness {
        final Player viewer = mock(Player.class), target = mock(Player.class);
        final Inventory inventory = mock(Inventory.class); final InventoryView view = mock(InventoryView.class);
        final ConfigurationManager configs = mock(ConfigurationManager.class); final YamlConfiguration file = new YamlConfiguration();
        final PlatformScheduler scheduler = mock(PlatformScheduler.class); final MessageService messages = mock(MessageService.class);
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>(); final PrivilegedInventoryViews views;
        final Map<Player, Object> leases = new HashMap<>();
        final String command;
        Harness(String command) { this(command, false); }
        Harness(String command, boolean fenced) {
            this.command = command;
            when(viewer.getUniqueId()).thenReturn(UUID.randomUUID()); when(target.getUniqueId()).thenReturn(UUID.randomUUID());
            when(viewer.isOnline()).thenReturn(true); when(target.isOnline()).thenReturn(true); when(viewer.hasPermission(anyString())).thenReturn(true);
            when(viewer.getOpenInventory()).thenReturn(view); when(view.getTopInventory()).thenReturn(inventory);
            when(configs.file(anyString())).thenReturn(file);
            doAnswer(c -> { tasks.add(c.getArgument(1)); return null; }).when(scheduler).runLaterEntity(eq(viewer), any(), any(), eq(1L));
            when(scheduler.runGlobalAtFixedRate(any(),anyLong(),anyLong())).thenReturn(() -> { });
            leases.put(viewer, new Object());
            leases.put(target, new Object());
            views = fenced ? new PrivilegedInventoryViews(configs, scheduler, messages, leases::get)
                    : new PrivilegedInventoryViews(configs,scheduler,messages);
        }
        void open() { views.open(viewer,target,inventory,command); }
        void drain() { while(!tasks.isEmpty()) tasks.remove().run(); }
    }
}
