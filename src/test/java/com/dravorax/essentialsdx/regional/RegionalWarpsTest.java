package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravora.multiregion.api.*;
import com.dravora.multiregion.api.player.*;
import com.dravora.multiregion.api.provider.ProviderRegistry;
import com.dravora.multiregion.api.destination.DestinationCapabilities;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;
import org.mockito.*;

class RegionalWarpsTest {
    private static final RegionalSettings.Point POINT=new RegionalSettings.Point("survival",8.5,65,8.5,0,0);
    private static RegionalWarpStore.Warp warp(String name){return new RegionalWarpStore.Warp(name,UUID.randomUUID(),POINT);}
    private static final class Fixture implements AutoCloseable {
        final DravoraMultiRegionApi api=mock(DravoraMultiRegionApi.class);final PlayerAuthorityService authority=mock(PlayerAuthorityService.class);final ProviderRegistry providers=mock(ProviderRegistry.class);
        final RegionalWarpStore store=mock(RegionalWarpStore.class);final PlayerWriteQueue writes=new PlayerWriteQueue();final RegionalTravel travel=mock(RegionalTravel.class);
        final ConfigurationManager configs=mock(ConfigurationManager.class);final PlatformScheduler scheduler=mock(PlatformScheduler.class);final MessageService messages=mock(MessageService.class);
        final Player player=mock(Player.class);final World world=mock(World.class);final UUID id=UUID.randomUUID();final Runnable failed=mock(Runnable.class);
        final YamlConfiguration menu=new YamlConfiguration(),module=new YamlConfiguration();final Set<String> denied=new HashSet<>();
        final AtomicReference<Inventory> current=new AtomicReference<>(mock(Inventory.class));final InventoryView playerView=mock(InventoryView.class);final BlockingQueue<Runnable> callbacks=new LinkedBlockingQueue<>();
        final Thread owner=Thread.currentThread();final MockedStatic<Bukkit> bukkit;final MockedStatic<Material> materials;final MockedConstruction<ItemStack> items;final RegionalWarps warps;
        Fixture(RegionalWarpStore.Warp... initial)throws Exception {
            var regional=RegionalSettingsTest.defaults();regional.set("enabled",true);regional.set("features.shared-warps",true);var settings=RegionalSettings.parse(regional);module.set("enabled",true);
            when(configs.file(anyString())).thenReturn(module);when(configs.file("modules/warps/menu.yml")).thenReturn(menu);when(configs.file(RegionalSettings.FILE)).thenReturn(regional);
            when(messages.menuLegacy(anyString(),anyMap())).thenAnswer(c->c.getArgument(0));when(player.getUniqueId()).thenReturn(id);when(player.isOnline()).thenReturn(true);
            when(player.hasPermission(anyString())).thenAnswer(c->{assertSame(owner,Thread.currentThread(),"Permissions must be queried on actor owner");return !denied.contains(c.getArgument(0));});
            when(world.getName()).thenReturn("world");when(player.getLocation()).thenReturn(new Location(world,8.5,65,8.5));
            when(api.authority()).thenReturn(authority);when(authority.currentWrite(id)).thenReturn(Optional.of(new FencedPlayerWrite(UUID.randomUUID(),settings.serverId(),"eu",1,0)));
            when(api.providers()).thenReturn(providers);when(playerView.getTopInventory()).thenAnswer(c->current.get());when(player.getOpenInventory()).thenReturn(playerView);
            when(player.openInventory(any(Inventory.class))).thenAnswer(c->{current.set(c.getArgument(0));return playerView;});doAnswer(c->{current.set(mock(Inventory.class));return null;}).when(player).closeInventory();
            doAnswer(c->{callbacks.add(c.getArgument(1));return null;}).when(scheduler).runEntity(any(),any(),any());
            when(store.snapshot()).thenReturn(new RegionalWarpStore.Snapshot(0,List.of(initial)));when(store.changedSince(anyLong())).thenReturn(Optional.empty());when(store.find(anyString())).thenAnswer(c->Arrays.stream(initial).filter(w->w.name().equals(c.getArgument(0))).findFirst());
            when(store.apply(any(),any())).thenReturn(RegionalWarpStore.Result.SAVED);
            bukkit=mockStatic(Bukkit.class);materials=mockStatic(Material.class);items=mockConstruction(ItemStack.class,(item,context)->when(item.getItemMeta()).thenReturn(mock(ItemMeta.class)));
            var material=mock(Material.class);when(material.isItem()).thenReturn(true);materials.when(()->Material.matchMaterial(anyString())).thenReturn(material);
            bukkit.when(()->Bukkit.createInventory(any(InventoryHolder.class),anyInt(),anyString())).thenAnswer(c->{var inv=mock(Inventory.class);when(inv.getHolder()).thenReturn(c.getArgument(0));when(inv.getSize()).thenReturn(c.getArgument(1));return inv;});
            warps=new RegionalWarps(api,settings,configs,messages,scheduler,store,writes,travel,failed);when(providers.selected(DestinationCapabilities.WARPS)).thenReturn(Optional.of(warps));
        }
        CommandContext context(String command,String...args){return new CommandContext(player,"essentialsdx:"+command,args,messages);}
        void command(String command,String...args){warps.command(command,context(command,args));}
        RegionalWarps.View view(){return current.get().getHolder() instanceof RegionalWarps.View v?v:null;}
        void until(BooleanSupplier condition)throws Exception{long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);while(!condition.getAsBoolean()&&System.nanoTime()<end){var task=callbacks.poll(20,TimeUnit.MILLISECONDS);if(task!=null)task.run();}assertTrue(condition.getAsBoolean());}
        InventoryClickEvent click(int slot,ClickType type){var e=mock(InventoryClickEvent.class);when(e.getView()).thenReturn(playerView);when(e.getWhoClicked()).thenReturn(player);when(e.getRawSlot()).thenReturn(slot);when(e.getClick()).thenReturn(type);warps.click(e);return e;}
        @Override public void close(){warps.close();writes.close();items.close();materials.close();bukkit.close();}
    }
    @Test void centeredCardsAndShortcutsHaveOneOwnerAdmission()throws Exception {
        try(var f=new Fixture(warp("town"))){f.command("warps");assertTrue(f.view().actions.containsKey(22));var shift=f.click(22,ClickType.SHIFT_LEFT);verify(shift).setCancelled(true);assertFalse(f.view().used);
            var drag=mock(InventoryDragEvent.class);when(drag.getView()).thenReturn(f.playerView);f.warps.drag(drag);verify(drag).setCancelled(true);
            f.click(22,ClickType.LEFT);f.click(22,ClickType.LEFT);assertEquals(1,f.callbacks.size());
        }
    }
    @Test void saveOnlyRoleCanConfirmAndRapidClicksCommitOnce()throws Exception {
        try(var f=new Fixture()){
            f.denied.add("essentialsdx.command.warp");f.command("setwarp","shop");f.until(()->f.view()!=null);assertEquals(27,f.current.get().getSize());verify(f.store,never()).apply(any(),any());
            f.click(15,ClickType.LEFT);f.click(15,ClickType.LEFT);f.callbacks.remove().run();f.until(()->f.view()==null);
            verify(f.store,times(1)).apply(argThat(e->e.name().equals("shop")&&e.point().equals(POINT)),any());verify(f.messages).send(f.player,"warps.set",Map.of("warp","shop"));
        }
    }
    @Test void revokedPermissionConfigurationAndProviderCannotConfirm()throws Exception {
        for(int scenario=0;scenario<3;scenario++)try(var f=new Fixture()){
            f.command("setwarp","shop");f.until(()->f.view()!=null);
            if(scenario==0)f.denied.add("essentialsdx.command.setwarp");if(scenario==1)when(f.configs.revision()).thenReturn(1L);if(scenario==2)when(f.providers.selected(DestinationCapabilities.WARPS)).thenReturn(Optional.empty());
            f.click(15,ClickType.LEFT);verify(f.store,never()).apply(any(),any());assertTrue(f.callbacks.isEmpty());
        }
    }
    @Test void failureNeverAcknowledgesAndCannotReplaceNewerInventory()throws Exception {
        try(var f=new Fixture()){
            var failed=new AtomicBoolean();doAnswer(c->{failed.set(true);return null;}).when(f.messages).send(f.player,"warps.save-failed");when(f.store.apply(any(),any())).thenThrow(new IllegalStateException("fixture"));
            f.command("setwarp","shop");f.until(()->f.view()!=null);f.click(15,ClickType.LEFT);f.callbacks.remove().run();var other=mock(Inventory.class);f.current.set(other);f.until(failed::get);
            assertSame(other,f.current.get());verify(f.messages,never()).send(f.player,"warps.set",Map.of("warp","shop"));verify(f.failed).run();
        }
    }
    @Test void staleBedAndDestinationAccessCannotTravelOrLeakIntoSuggestions()throws Exception {
        var town=warp("town");var secret=warp("secret");try(var f=new Fixture(town,secret)){
            f.menu.set("destinations.secret.permission","server.secret");f.denied.add("server.secret");f.menu.set("hide-locked",false);f.command("warp");assertEquals(Set.of(23,47,49),f.view().actions.keySet());
            assertEquals(List.of("town"),f.warps.complete("warp",f.context("warp","")));assertEquals(List.of("town","secret"),f.warps.complete("delwarp",f.context("delwarp","")));assertTrue(f.warps.complete("warps",f.context("warps","")).isEmpty());
            var changed=new AtomicBoolean();doAnswer(c->{changed.set(true);return null;}).when(f.messages).sendRaw(eq(f.player),contains("Warp, access or settings changed"));
            when(f.store.find("town")).thenReturn(Optional.of(warp("town")));f.click(23,ClickType.LEFT);
            // town sorts after secret; locked secret has no travel callback.
            f.until(changed::get);verifyNoInteractions(f.travel);
            var denied=new AtomicBoolean();doAnswer(c->{denied.set(true);return null;}).when(f.messages).send(f.player,"error.no-permission");
            f.command("warp","secret");f.until(denied::get);verifyNoInteractions(f.travel);
        }
    }
    @Test void revisionPollRefreshesOnlyCurrentMenusAndCoalescesInflightReads()throws Exception {
        try(var f=new Fixture()){
            var start=new CountDownLatch(1);var release=new CountDownLatch(1);when(f.store.changedSince(0)).thenAnswer(c->{start.countDown();assertTrue(release.await(5,TimeUnit.SECONDS));return Optional.of(new RegionalWarpStore.Snapshot(1,List.of(warp("new"))));});
            f.command("warps");var old=f.current.get();f.warps.poll();assertTrue(start.await(5,TimeUnit.SECONDS));f.warps.poll();release.countDown();f.until(()->f.current.get()!=old);
            assertTrue(f.view().actions.containsKey(22));verify(f.store,times(1)).changedSince(0);
            var other=mock(Inventory.class);f.current.set(other);when(f.store.changedSince(1)).thenReturn(Optional.of(new RegionalWarpStore.Snapshot(2,List.of(warp("another")))));f.warps.poll();var callback=f.callbacks.poll(5,TimeUnit.SECONDS);assertNotNull(callback);callback.run();assertSame(other,f.current.get());
            f.writes.submit(new UUID(0,3),()->null).get(5,TimeUnit.SECONDS);when(f.store.changedSince(2)).thenReturn(Optional.of(new RegionalWarpStore.Snapshot(1,List.of())));f.warps.poll();f.until(f.warps::unavailable);assertSame(other,f.current.get());
            f.writes.submit(new UUID(0,3),()->null).get(5,TimeUnit.SECONDS);when(f.store.changedSince(2)).thenReturn(Optional.empty());clearInvocations(f.store);f.warps.poll();f.writes.submit(new UUID(0,3),()->null).get(5,TimeUnit.SECONDS);
            assertTrue(f.warps.unavailable());verify(f.store,never()).changedSince(anyLong());assertThrows(ExecutionException.class,()->f.warps.resolve(f.id,"new").toCompletableFuture().get(5,TimeUnit.SECONDS));
        }
    }
    @Test void typedProviderIsPureDataAndPollingFailurePausesAdmissionUntilRecovery()throws Exception {
        var town=warp("town");try(var f=new Fixture(town)){
            clearInvocations(f.player);assertEquals(List.of("town"),f.warps.list(f.id).toCompletableFuture().get(5,TimeUnit.SECONDS));assertEquals(RegionalTravel.logical(POINT),f.warps.resolve(f.id,"town").toCompletableFuture().get(5,TimeUnit.SECONDS).orElseThrow());verifyNoInteractions(f.player);
            when(f.store.changedSince(anyLong())).thenThrow(new IllegalStateException("fixture"));f.warps.poll();f.until(f.warps::unavailable);f.command("warps");assertNull(f.view());
            f.writes.submit(new UUID(0,3),()->null).get(5,TimeUnit.SECONDS);doReturn(Optional.empty()).when(f.store).changedSince(anyLong());f.warps.poll();f.until(()->!f.warps.unavailable());f.command("warps");assertNotNull(f.view());
        }
    }
    @Test void disabledMenuListsNamesWithoutOpeningAndCuratedMenusHideUnlistedNames()throws Exception {
        try(var f=new Fixture(warp("shop"),warp("hidden"))){
            f.module.set("open-menu-when-no-name",false);f.menu.set("show-unlisted",false);f.menu.set("destinations.shop.enabled",true);f.command("warps");assertNull(f.view());
            verify(f.messages).send(f.player,"warps.list",Map.of("warps","shop"));assertEquals(List.of("shop"),f.warps.complete("warp",f.context("warp","")));
        }
    }

    @Test void hubWarpUsesItsOwnPermissionAndRechecksTheSharedWarpRuleAndRevision() throws Exception {
        var hub = warp("hub");
        try (var f = new Fixture(hub)) {
            f.denied.add("essentialsdx.command.warp");
            f.menu.set("destinations.hub.permission", "server.hub");
            var access = new AtomicBoolean(true);
            var guard = new AtomicReference<BooleanSupplier>();
            var durable = new AtomicReference<RegionalTravel.SavedSubmission>();
            doAnswer(call -> { guard.set(call.getArgument(2)); durable.set(call.getArgument(3)); return null; })
                    .when(f.travel).hubWarp(any(), any(), any(), any());
            f.warps.hub(f.player, "hub", access::get);
            f.until(() -> guard.get() != null);
            assertTrue(guard.get().getAsBoolean());
            UUID operation = UUID.randomUUID();
            var owner = f.authority.currentWrite(f.id).orElseThrow();
            when(f.store.submitTravel("hub", hub.revision(), f.id, operation, owner)).thenReturn(false);
            assertFalse(durable.get().submit(f.id, operation, owner));
            verify(f.store).submitTravel("hub", hub.revision(), f.id, operation, owner);

            f.denied.add("server.hub");
            assertFalse(guard.get().getAsBoolean());
            f.denied.remove("server.hub");
            access.set(false);
            assertFalse(guard.get().getAsBoolean());
            access.set(true);
            f.module.set("commands.warp", false);
            assertFalse(guard.get().getAsBoolean());
            verify(f.travel, never()).warp(any(), any(), any(), any());
        }
    }
}
