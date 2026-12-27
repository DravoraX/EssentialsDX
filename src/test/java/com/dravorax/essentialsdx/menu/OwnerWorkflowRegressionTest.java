package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.*;
import com.dravorax.essentialsdx.module.ModuleManager;
import com.dravorax.essentialsdx.storage.LocationRepository;
import java.util.*;
import org.bukkit.Material;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.Inventory;
import org.junit.jupiter.api.Test;

class OwnerWorkflowRegressionTest {
    @Test void setupModuleSelectionHasAnAccessibleReviewAndExplicitApplyPath() {
        try(var h=new TravelMenuControllerTest.Harness()) {
            var jobs=new ArrayDeque<Runnable>();var modules=mock(ModuleManager.class);var locations=mock(LocationRepository.class);
            var baseline=mock(ConfigurationManager.ReviewedState.class);when(baseline.revision()).thenReturn(1L);
            when(baseline.file(anyString())).thenAnswer(c->h.config(c.getArgument(0)));when(h.configs.prepareReview()).thenReturn(baseline);
            h.config("modules/teleport/config.yml").set("enabled",false);
            doAnswer(c->{jobs.add(c.getArgument(0));return null;}).when(h.scheduler).runAsync(any(Runnable.class));
            doAnswer(c->{((Runnable)c.getArgument(1)).run();return null;}).when(h.scheduler).runEntity(eq(h.player),any(),any());
            var controller=new SetupMenuController(h.configs,modules,h.scheduler,h.messages,locations,mock(com.dravorax.essentialsdx.region.RegionProviderRegistry.class));
            controller.open(h.player);jobs.remove().run();
            setupClick(h,controller,16);h.tick();setupClick(h,controller,10);h.tick();
            assertEquals(Material.LIME_CONCRETE,h.item(40).getType());
            assertTrue(h.item(10).getItemMeta().getLore().contains("<body>Active now: OFF</body>"));
            verify(h.configs,never()).saveReviewedSetup(anyList(),any(),any(),any(),any(),any(),any());
            setupClick(h,controller,40);h.tick();setupClick(h,controller,40);h.tick();jobs.remove().run();
            verify(h.configs).saveReviewedSetup(argThat(edits->edits.stream().anyMatch(e->e.file().equals("modules/teleport/config.yml")&&e.path().equals("enabled")&&Boolean.TRUE.equals(e.value()))),same(baseline),same(locations),isNull(),isNull(),isNull(),isNull());
        }
    }
    private static void setupClick(TravelMenuControllerTest.Harness h,SetupMenuController controller,int slot) {
        var click=mock(InventoryClickEvent.class);when(click.getView()).thenReturn(h.view);when(click.getWhoClicked()).thenReturn(h.player);
        when(click.getRawSlot()).thenReturn(slot);when(click.getClick()).thenReturn(ClickType.LEFT);controller.click(click);
    }
    @Test void reloadPreviewHasGreenAndRedBlocksAndOnlyGreenCommitsOnce() {
        try(var h=new TravelMenuControllerTest.Harness()) {
            var jobs=new ArrayDeque<Runnable>();var modules=mock(ModuleManager.class);
            doAnswer(c->{jobs.add(c.getArgument(0));return null;}).when(h.scheduler).runAsync(any(),any());
            doAnswer(c->{((Runnable)c.getArgument(1)).run();return null;}).when(h.scheduler).runEntity(eq(h.player),any(),any());
            var baseline=mock(ConfigurationManager.ReviewedState.class);
            when(baseline.changes()).thenReturn(List.of("modules/warps/menu.yml:entry-name"));
            when(h.configs.prepareReview()).thenReturn(baseline);
            when(h.configs.applyReviewedReload(baseline)).thenReturn(new ConfigurationManager.Preview(2,List.of("menu"),List.of()));
            var controller=new ReloadMenuController(h.configs,modules,h.scheduler,h.messages,null);
            controller.open(h.player);assertEquals(1,jobs.size());jobs.remove().run();
            assertEquals(Material.RED_CONCRETE,h.item(47).getType());assertEquals(Material.LIME_CONCRETE,h.item(51).getType());
            verify(h.configs,never()).applyReviewedReload(any());
            var click=mock(InventoryClickEvent.class);when(click.getView()).thenReturn(h.view);when(click.getWhoClicked()).thenReturn(h.player);
            when(click.getRawSlot()).thenReturn(51);when(click.getClick()).thenReturn(ClickType.LEFT);
            controller.click(click);controller.click(click);assertEquals(1,h.queued.size());h.tick();
            assertEquals(1,jobs.size());jobs.remove().run();verify(h.configs,times(1)).applyReviewedReload(baseline);verify(modules).reload();
        }
    }
    @Test void reloadCancelAndPermissionRevocationDoNotApply() {
        for(boolean cancel:List.of(true,false))try(var h=new TravelMenuControllerTest.Harness()) {
            var jobs=new ArrayDeque<Runnable>();doAnswer(c->{jobs.add(c.getArgument(0));return null;}).when(h.scheduler).runAsync(any(),any());
            doAnswer(c->{((Runnable)c.getArgument(1)).run();return null;}).when(h.scheduler).runEntity(eq(h.player),any(),any());
            when(h.configs.prepareReview()).thenReturn(mock(ConfigurationManager.ReviewedState.class));
            var controller=new ReloadMenuController(h.configs,mock(ModuleManager.class),h.scheduler,h.messages,null);
            controller.open(h.player);jobs.remove().run();
            var click=mock(InventoryClickEvent.class);when(click.getView()).thenReturn(h.view);when(click.getWhoClicked()).thenReturn(h.player);
            when(click.getRawSlot()).thenReturn(cancel?47:51);when(click.getClick()).thenReturn(ClickType.LEFT);
            controller.click(click);if(!cancel)h.permissions.put("essentialsdx.admin.reload",false);h.tick();
            assertTrue(jobs.isEmpty());verify(h.configs,never()).applyReviewedReload(any());
        }
    }
    @Test void brokenReloadShowsTheExactFileWithoutReplacingTheWorkingConfig() {
        try(var h=new TravelMenuControllerTest.Harness()) {
            doAnswer(c->{((Runnable)c.getArgument(0)).run();return null;}).when(h.scheduler).runAsync(any(),any());
            doAnswer(c->{((Runnable)c.getArgument(1)).run();return null;}).when(h.scheduler).runEntity(eq(h.player),any(),any());
            when(h.configs.prepareReview()).thenThrow(new ConfigurationException(List.of("modules/warps/menu.yml: malformed YAML at line 7")));
            new ReloadMenuController(h.configs,mock(ModuleManager.class),h.scheduler,h.messages,null).open(h.player);
            assertTrue(h.item(10).getItemMeta().getLore().getFirst().contains("modules/warps/menu.yml"));
            verify(h.configs,never()).applyReviewedReload(any());
        }
    }
    @Test void openWarpViewsRefreshAfterCommitAndCannotReopenAClosedOrForeignView() {
        try(var h=new TravelMenuControllerTest.Harness()) {
            var repository=mock(LocationRepository.class);var signal=new java.util.concurrent.atomic.AtomicReference<Runnable>();
            when(repository.onWarpsChanged(any())).thenAnswer(c->{signal.set(c.getArgument(0));return (Runnable)()->{};});
            when(h.configs.onReload(any())).thenReturn(()->{});
            doAnswer(c->{h.queued.add(c.getArgument(1));return null;}).when(h.scheduler).runEntity(eq(h.player),any(),any());
            h.controller.watchWarps(repository);h.warp("first",TravelMenuControllerTest.A);h.openWarps();Inventory old=h.current;
            h.warp("second",TravelMenuControllerTest.B);signal.get().run();signal.get().run();assertEquals(1,h.queued.size());h.tick();
            assertNotSame(old,h.current);assertTrue(h.actionableSlots().containsAll(Set.of(0,1)));
            signal.get().run();h.current=mock(Inventory.class);Inventory foreign=h.current;h.tick();assertSame(foreign,h.current);
            h.controller.close();signal.get().run();assertTrue(h.queued.isEmpty());
        }
    }
    @Test void warpPermissionAndFreshPaginationAreNotOnlyVisual() {
        try(var h=new TravelMenuControllerTest.Harness()) {
            var config=h.config("modules/warps/menu.yml");config.set("content-slots",List.of(10));
            config.set("entry-name","<destination>");
            config.set("destinations.vip.permission","warp.vip");h.permissions.put("warp.vip",false);
            h.warp("a",TravelMenuControllerTest.A);h.warp("vip",TravelMenuControllerTest.B);h.openWarps();
            assertNull(h.item(53));h.warp("z",TravelMenuControllerTest.B);h.openWarps();
            h.liveWarps.remove("z");h.warp("b",TravelMenuControllerTest.A);h.click(53,ClickType.LEFT);h.tick();
            assertTrue(h.item(10).getItemMeta().getDisplayName().contains("b"),"Next page re-resolves the live library, not the original list");
        }
    }
    @Test void committedUpdateDuringWarpRebuildQueuesTheNewestViewInsteadOfLosingTheSignal() {
        try(var h=new TravelMenuControllerTest.Harness()) {
            var repository=mock(LocationRepository.class);var signal=new java.util.concurrent.atomic.AtomicReference<Runnable>();
            when(repository.onWarpsChanged(any())).thenAnswer(c->{signal.set(c.getArgument(0));return (Runnable)()->{};});
            when(h.configs.onReload(any())).thenReturn(()->{});
            doAnswer(c->{h.queued.add(c.getArgument(1));return null;}).when(h.scheduler).runEntity(eq(h.player),any(),any());
            h.controller.watchWarps(repository);h.warp("first",TravelMenuControllerTest.A);h.openWarps();
            var once=new java.util.concurrent.atomic.AtomicBoolean();
            when(h.warps.list()).thenAnswer(c->{
                Map<String,com.dravorax.essentialsdx.api.model.StoredLocation> snapshot=new LinkedHashMap<>(h.liveWarps);
                if(once.compareAndSet(false,true)){h.warp("second",TravelMenuControllerTest.B);signal.get().run();}
                return snapshot;
            });
            signal.get().run();h.tick();assertEquals(1,h.queued.size(),"Concurrent commit needs a follow-up on the new view");
            h.tick();assertTrue(h.actionableSlots().containsAll(Set.of(0,1)));assertTrue(h.queued.isEmpty());
            h.controller.close();
        }
    }
}
