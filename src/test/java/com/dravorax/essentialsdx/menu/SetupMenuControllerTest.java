package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.module.ModuleManager;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.storage.LocationRepository;
import java.lang.reflect.*;
import java.util.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.junit.jupiter.api.Test;

class SetupMenuControllerTest {
    @Test void openingValidatesOffThreadAndDoesNotReplaceANewerView() {
        var h = new Harness(); h.controller.open(h.player);
        verify(h.configs, never()).prepareReview();
        when(h.view.getTopInventory()).thenReturn(mock(Inventory.class));
        h.work.removeFirst().run();
        verify(h.configs).prepareReview(); verify(h.player, never()).openInventory(any(Inventory.class));
    }
    @Test void applyingUsesCapturedDiskBaselineAndCannotRunTwice() throws Exception {
        var h = new Harness(); Object draft = h.draft();
        h.apply(draft); h.apply(draft); assertEquals(1, h.work.size());
        h.work.removeFirst().run();
        verify(h.configs).saveReviewedSetup(anyList(), same(h.baseline), same(h.locations), isNull(), isNull(), isNull(), isNull());
        verify(h.configs, never()).saveReviewedChanges(anyList(), anyLong());
        verify(h.modules).reload();
    }
    @Test void permissionRevocationBeforeAsyncSavePreventsWriting() throws Exception {
        var h = new Harness(); h.apply(h.draft());
        when(h.player.hasPermission("essentialsdx.admin.setup")).thenReturn(false);
        h.work.removeFirst().run();
        verify(h.configs, never()).saveReviewedSetup(anyList(), any(), any(), any(), any(), any(), any());
        verify(h.modules, never()).reload();
    }
    @Test void reviewContentCannotCoverApplyControlOrLoseAModule() throws Exception {
        Field field = SetupMenuController.class.getDeclaredField("CONTENT"); field.setAccessible(true);
        var slots = (List<?>) field.get(null);
        assertFalse(slots.contains(40)); assertEquals(slots.size(), new HashSet<>(slots).size());
        var modules = new ArrayList<ModuleManager.Module>();
        for (int page = 0; modules.size() < ModuleManager.Module.values().length; page++) {
            var entries = SetupMenuController.modulePage(page);
            assertFalse(entries.isEmpty()); assertTrue(entries.size() <= 8);
            modules.addAll(entries);
        }
        assertEquals(List.of(ModuleManager.Module.values()), modules);
        assertEquals(SetupMenuController.modulePage(0), SetupMenuController.modulePage(-1));
    }
    private static class Harness {
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final ConfigurationManager.ReviewedState baseline = mock(ConfigurationManager.ReviewedState.class);
        final ModuleManager modules = mock(ModuleManager.class);
        final LocationRepository locations = mock(LocationRepository.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final Player player = mock(Player.class);
        final InventoryView view = mock(InventoryView.class);
        final ArrayDeque<Runnable> work = new ArrayDeque<>();
        final SetupMenuController controller;
        Harness() {
            when(player.isOnline()).thenReturn(true); when(player.hasPermission(anyString())).thenReturn(true);
            when(player.getOpenInventory()).thenReturn(view); when(view.getTopInventory()).thenReturn(mock(Inventory.class));
            when(configs.revision()).thenReturn(1L); when(baseline.revision()).thenReturn(1L);
            when(configs.prepareReview()).thenReturn(baseline);
            doAnswer(call -> { work.add(call.getArgument(0)); return null; }).when(scheduler).runAsync(any());
            doAnswer(call -> { ((Runnable) call.getArgument(1)).run(); return null; }).when(scheduler).runEntity(eq(player), any(), any());
            controller = new SetupMenuController(configs, modules, scheduler, mock(MessageService.class),
                    locations, mock(RegionProviderRegistry.class));
        }
        Object draft() throws Exception {
            var type = Class.forName(SetupMenuController.class.getName() + "$Draft");
            var constructor = type.getDeclaredConstructor(ConfigurationManager.ReviewedState.class, StoredLocation.class, StoredLocation.class);
            constructor.setAccessible(true); return constructor.newInstance(baseline, null, null);
        }
        void apply(Object draft) throws Exception {
            Method method = SetupMenuController.class.getDeclaredMethod("apply", Player.class, draft.getClass());
            method.setAccessible(true); method.invoke(controller, player, draft);
            // This unit fixture tests persistence, not native result rendering. A newer
            // owner view must be preserved when the asynchronous acknowledgement arrives.
            when(view.getTopInventory()).thenReturn(mock(Inventory.class));
        }
    }
}
