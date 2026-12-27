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
import org.mockito.MockedStatic;
import org.mockito.MockedConstruction;

class RegionalHomesTest {
    private static final class Fixture implements AutoCloseable {
        final DravoraMultiRegionApi api=mock(DravoraMultiRegionApi.class);final PlayerAuthorityService authority=mock(PlayerAuthorityService.class);
        final ProviderRegistry providers=mock(ProviderRegistry.class);
        final RegionalHomeStore store=mock(RegionalHomeStore.class);final PlayerWriteQueue writes=new PlayerWriteQueue();final RegionalTravel travel=mock(RegionalTravel.class);
        final ConfigurationManager configs=mock(ConfigurationManager.class);final PlatformScheduler scheduler=mock(PlatformScheduler.class);final MessageService messages=mock(MessageService.class);
        final Player player=mock(Player.class);final World world=mock(World.class);final UUID id=UUID.randomUUID();final Runnable failed=mock(Runnable.class);
        final AtomicReference<Inventory> current=new AtomicReference<>(mock(Inventory.class));final InventoryView playerView=mock(InventoryView.class);
        final BlockingQueue<Runnable> callbacks=new LinkedBlockingQueue<>();final Set<String> denied=new HashSet<>();
        final Thread ownerThread=Thread.currentThread();final AtomicBoolean failureMessage=new AtomicBoolean();
        final MockedStatic<Bukkit> bukkit;final MockedStatic<Material> materials;final MockedConstruction<ItemStack> stacks;
        final RegionalHomes homes;final RegionalSettings settings;
        Fixture()throws Exception {
            var regional=RegionalSettingsTest.defaults();regional.set("enabled",true);regional.set("features.shared-homes",true);settings=RegionalSettings.parse(regional);
            var module=new YamlConfiguration();module.set("enabled",true);var core=new YamlConfiguration();core.set("homes.default-limit",5);core.set("homes.maximum-configurable-limit",100);
            when(configs.file(anyString())).thenReturn(module);when(configs.file(RegionalSettings.FILE)).thenReturn(regional);when(configs.file("config.yml")).thenReturn(core);
            when(messages.menuLegacy(anyString(),anyMap())).thenAnswer(c->c.getArgument(0));when(player.getUniqueId()).thenReturn(id);when(player.isOnline()).thenReturn(true);
            when(player.hasPermission(anyString())).thenAnswer(c->{assertSame(ownerThread,Thread.currentThread(),"Permission provider must stay on actor owner");String node=c.getArgument(0);return !denied.contains(node)&&!node.startsWith("essentialsdx.homes.");});
            doAnswer(c->{failureMessage.set(true);return null;}).when(messages).send(player,"homes.save-failed");
            when(world.getName()).thenReturn("world");when(world.getUID()).thenReturn(UUID.randomUUID());when(player.getLocation()).thenReturn(new Location(world,8.5,65,8.5));
            when(api.authority()).thenReturn(authority);when(authority.currentWrite(id)).thenReturn(Optional.of(new FencedPlayerWrite(UUID.randomUUID(),settings.serverId(),"eu",1,0)));
            when(playerView.getTopInventory()).thenAnswer(c->current.get());when(player.getOpenInventory()).thenReturn(playerView);
            when(player.openInventory(any(Inventory.class))).thenAnswer(c->{current.set(c.getArgument(0));return playerView;});doAnswer(c->{current.set(mock(Inventory.class));return null;}).when(player).closeInventory();
            doAnswer(c->{callbacks.add(c.getArgument(1));return null;}).when(scheduler).runEntity(any(),any(),any());
            when(store.list(id)).thenReturn(List.of());when(store.find(eq(id),anyString())).thenReturn(Optional.empty());when(store.apply(any(),any(),anyInt())).thenReturn(RegionalHomeStore.Result.SAVED);
            bukkit=mockStatic(Bukkit.class);materials=mockStatic(Material.class);stacks=mockConstruction(ItemStack.class,(item,context)->when(item.getItemMeta()).thenReturn(mock(ItemMeta.class)));
            var icon=mock(Material.class);when(icon.isItem()).thenReturn(true);materials.when(()->Material.matchMaterial(anyString())).thenReturn(icon);
            bukkit.when(()->Bukkit.createInventory(any(InventoryHolder.class),anyInt(),anyString())).thenAnswer(c->{var inv=mock(Inventory.class);when(inv.getHolder()).thenReturn(c.getArgument(0));when(inv.getSize()).thenReturn(c.getArgument(1));return inv;});
            homes=new RegionalHomes(api,settings,configs,messages,scheduler,store,writes,travel,failed);
            when(api.providers()).thenReturn(providers);when(providers.selected(DestinationCapabilities.HOMES)).thenReturn(Optional.of(homes));
        }
        void command(String canonical,String... args){homes.command(canonical,new CommandContext(player,"essentialsdx:"+canonical,args,messages));}
        void until(BooleanSupplier condition)throws Exception {long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);while(!condition.getAsBoolean()&&System.nanoTime()<end){var callback=callbacks.poll(20,TimeUnit.MILLISECONDS);if(callback!=null)callback.run();}assertTrue(condition.getAsBoolean());}
        RegionalHomes.View view(){return current.get().getHolder() instanceof RegionalHomes.View v?v:null;}
        InventoryClickEvent click(int slot,ClickType type){var event=mock(InventoryClickEvent.class);when(event.getView()).thenReturn(playerView);when(event.getWhoClicked()).thenReturn(player);when(event.getRawSlot()).thenReturn(slot);when(event.getClick()).thenReturn(type);when(event.isRightClick()).thenReturn(type==ClickType.RIGHT);homes.click(event);return event;}
        @Override public void close(){homes.close();writes.close();stacks.close();materials.close();bukkit.close();}
    }
    @Test void fiveHomeDashboardAndDyesUseSharedLayoutAndRejectShortcuts()throws Exception {
        try(var f=new Fixture()) {
            f.command("homes");f.until(()->f.view()!=null);assertEquals(36,f.current.get().getSize());assertEquals(Set.of(20,21,22,23,24,31),f.view().actions.keySet());
            var shift=f.click(20,ClickType.SHIFT_LEFT);verify(shift).setCancelled(true);assertFalse(f.view().pending);
            var drag=mock(InventoryDragEvent.class);when(drag.getView()).thenReturn(f.playerView);f.homes.drag(drag);verify(drag).setCancelled(true);
            f.click(20,ClickType.LEFT);f.click(20,ClickType.LEFT);assertEquals(1,f.callbacks.size());f.callbacks.remove().run();f.until(()->f.current.get().getSize()==27);
            assertEquals(Set.of(11,15),f.view().actions.keySet());verify(f.store,never()).apply(any(),any(),anyInt());
        }
    }
    @Test void deniedSetActionLeavesDashboardUsable()throws Exception {
        try(var f=new Fixture()) {
            f.denied.add("essentialsdx.command.sethome");
            f.command("homes");
            f.until(()->f.view()!=null);
            var dashboard=f.view();
            f.click(20,ClickType.LEFT);
            f.callbacks.remove().run();
            verify(f.messages).send(f.player,"error.no-permission");
            assertSame(dashboard,f.view());
            f.click(31,ClickType.LEFT);
            f.callbacks.remove().run();
            assertNull(f.view());
            verify(f.store,never()).apply(any(),any(),anyInt());
        }
    }
    @Test void directSaveNeedsOnlyItsOwnPermissionAndDuplicateClicksCommitOnce()throws Exception {
        try(var f=new Fixture()) {
            f.denied.add("essentialsdx.command.home");f.command("sethome","base");f.until(()->f.view()!=null);
            assertEquals(27,f.current.get().getSize());f.click(15,ClickType.LEFT);f.click(15,ClickType.LEFT);f.callbacks.remove().run();
            assertTrue(f.view().pending);
            f.click(15,ClickType.LEFT);
            f.until(()->!(f.current.get().getHolder() instanceof RegionalHomes.View));
            verify(f.store,times(1)).apply(argThat(edit->edit.name().equals("base")&&edit.point().y()==65),any(),eq(5));verify(f.messages).send(f.player,"homes.set",Map.of("home","base"));
        }
    }
    @Test void revokedActionPermissionOrStaleRevisionCannotConfirmAWrite()throws Exception {
        for(boolean revision:List.of(false,true))try(var f=new Fixture()) {
            f.command("sethome","base");f.until(()->f.view()!=null);if(revision)when(f.configs.revision()).thenReturn(1L);else f.denied.add("essentialsdx.command.sethome");
            f.click(15,ClickType.LEFT);assertTrue(f.callbacks.isEmpty());verify(f.store,never()).apply(any(),any(),anyInt());
        }
    }
    @Test void databaseFailureNeverClaimsSuccessAndDoesNotReplaceAnotherView()throws Exception {
        try(var f=new Fixture()) {
            when(f.store.apply(any(),any(),anyInt())).thenThrow(new IllegalStateException("Storage unavailable"));f.command("sethome","base");f.until(()->f.view()!=null);
            f.click(15,ClickType.LEFT);f.callbacks.remove().run();var other=mock(Inventory.class);f.current.set(other);f.until(f.failureMessage::get);
            verify(f.messages).send(f.player,"homes.save-failed");verify(f.messages,never()).send(f.player,"homes.set",Map.of("home","base"));verify(f.failed).run();assertSame(other,f.current.get());
        }
    }
    @Test void failedDashboardRefreshDoesNotStrandTheConsumedReview()throws Exception {
        try(var f = new Fixture()) {
            when(f.store.list(f.id)).thenThrow(new IllegalStateException("Dashboard unavailable"));
            f.command("sethome", "base");
            f.until(() -> f.view() != null);
            f.click(15, ClickType.LEFT);
            f.callbacks.remove().run();
            f.until(f.failureMessage::get);
            verify(f.messages).send(f.player, "homes.set", Map.of("home", "base"));
            verify(f.player).closeInventory();
            assertNull(f.view());
        }
    }
    @Test void typedProviderReadsLogicalHomesWithoutBukkitAccess()throws Exception {
        try(var f=new Fixture()) {
            var point=new RegionalSettings.Point("survival",8.5,65,8.5,45,10);var home=new RegionalHomeStore.Home("base",UUID.randomUUID(),point);
            when(f.store.list(f.id)).thenReturn(List.of(home));when(f.store.find(f.id,"base")).thenReturn(Optional.of(home));clearInvocations(f.player);
            assertEquals(List.of("base"),f.homes.list(f.id).toCompletableFuture().get(5,TimeUnit.SECONDS));assertEquals(RegionalTravel.logical(point),f.homes.resolve(f.id,"base").toCompletableFuture().get(5,TimeUnit.SECONDS).orElseThrow());verifyNoInteractions(f.player);
        }
    }
    @Test void selectingAnotherHomesProviderInvalidatesAReviewedEdit()throws Exception {
        try(var f=new Fixture()) {
            f.command("sethome","base");f.until(()->f.view()!=null);when(f.providers.selected(DestinationCapabilities.HOMES)).thenReturn(Optional.empty());
            f.click(15,ClickType.LEFT);assertTrue(f.callbacks.isEmpty());verify(f.store,never()).apply(any(),any(),anyInt());
        }
    }
    @Test void disabledDashboardUsesTextAndSingleHomeTravelInsteadOfOpeningMenus()throws Exception {
        try(var f=new Fixture()) {
            f.configs.file("modules/homes/config.yml").set("open-menu-when-no-name",false);
            var point=new RegionalSettings.Point("survival",8.5,65,8.5,0,0);var home=new RegionalHomeStore.Home("base",UUID.randomUUID(),point);
            when(f.store.list(f.id)).thenReturn(List.of(home));when(f.store.find(f.id,"base")).thenReturn(Optional.of(home));
            var listed=new AtomicBoolean();doAnswer(c->{listed.set(true);return null;}).when(f.messages).send(f.player,"homes.list",Map.of("homes","base"));
            f.command("homes");f.until(listed::get);assertNull(f.view());verifyNoInteractions(f.travel);
            var moved=new AtomicBoolean();doAnswer(c->{moved.set(true);return null;}).when(f.travel).home(eq(f.player),eq(point),any(),any());
            f.command("home");f.until(moved::get);assertNull(f.view());
        }
    }
}
