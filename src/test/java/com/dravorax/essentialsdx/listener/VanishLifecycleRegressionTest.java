package com.dravorax.essentialsdx.listener;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.command.NicknameCommands;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.*;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class VanishLifecycleRegressionTest {
    @Test void returningVanishedStaffIsSilentUnlessOwnerExplicitlyAllowsPresence() {
        var player=mock(Player.class); var id=UUID.randomUUID(); when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn("HiddenStaff"); when(player.hasPlayedBefore()).thenReturn(true);
        var users=new UserStateService();users.toggleVanish(id);
        var configs=mock(ConfigurationManager.class);var vanish=new YamlConfiguration();var join=new YamlConfiguration();join.set("join-sound","");
        var spawn=new YamlConfiguration();spawn.set("enabled",false);
        when(configs.file(anyString())).thenAnswer(c->switch((String)c.getArgument(0)){
            case "modules/vanish/config.yml"->vanish;case "modules/spawn/config.yml"->spawn;default->join;});
        var profiles=mock(PlayerProfileRepository.class);
        when(profiles.joinDurably(eq(id),anyString(),anyLong())).thenReturn(java.util.concurrent.CompletableFuture.completedFuture(null));
        var messages=mock(MessageService.class);when(messages.legacy(anyString(),anyMap())).thenReturn("Public join");
        var listener=new PlayerLifecycleListener(profiles,users,mock(NicknameCommands.class),configs,messages,
                mock(com.dravorax.essentialsdx.menu.WelcomeMenuController.class),mock(PlatformScheduler.class),
                mock(com.dravorax.essentialsdx.storage.LocationRepository.class),mock(com.dravorax.essentialsdx.teleport.TeleportCoordinator.class));
        var event=mock(PlayerJoinEvent.class);when(event.getPlayer()).thenReturn(player);listener.onJoin(event);
        verify(event).setJoinMessage(null); verify(messages,never()).legacy(anyString(),anyMap());
        vanish.set("hide-join-quit-messages",false);clearInvocations(event);listener.onJoin(event);verify(event).setJoinMessage("Public join");
    }

    @Test void disableRetainsInteractionGuardUntilAllViewerRevealsFinish() throws Exception {
        try(var h=new Harness()) {
            h.file.set("enabled",false);h.tick.run();assertEquals(1,h.tasks.size());h.tasks.remove().run();
            assertFalse(h.users.vanished(h.id));assertTrue(h.users.vanishProtected(h.id));
            var interact=mock(PlayerInteractEvent.class);when(interact.getPlayer()).thenReturn(h.target);h.listener.onInteract(interact);verify(interact).setCancelled(true);
            h.tasks.remove().run();verify(h.viewer).showPlayer(h.plugin,h.target);assertFalse(h.users.vanishProtected(h.id));
            clearInvocations(interact);h.listener.onInteract(interact);verify(interact,never()).setCancelled(true);
        }
    }
    @Test void reactivationCannotBeUndoneByAnOlderRevealCallback() throws Exception {
        try(var h=new Harness()) {
            h.file.set("enabled",false);h.tick.run();h.tasks.remove().run();
            h.file.set("enabled",true);h.users.toggleVanish(h.id);h.tasks.remove().run();
            verify(h.viewer).hidePlayer(h.plugin,h.target);assertTrue(h.users.vanished(h.id));
            verify(h.viewer,never()).showPlayer(h.plugin,h.target);
        }
    }
    @Test void rejectedViewerRevealKeepsProtectionAndRetriesOnTheExistingTimer() throws Exception {
        try(var h=new Harness()) {
            h.file.set("enabled",false);h.tick.run();h.tasks.remove().run();
            h.tasks.remove();h.lastRetired.run(); // Scheduling failed: the viewer action never ran.
            assertTrue(h.users.vanishProtected(h.id));
            h.tick.run();h.tasks.remove().run();h.tasks.remove().run();
            verify(h.viewer).showPlayer(h.plugin,h.target);assertFalse(h.users.vanishProtected(h.id));
        }
    }
    @Test void existingViewerPermissionGrantAndRevocationAreReconciledOnItsOwner() throws Exception {
        try(var h=new Harness()) {
            h.tick.run();verify(h.viewer,never()).hasPermission(anyString());
            h.runAll();verify(h.viewer).hidePlayer(h.plugin,h.target);
            clearInvocations(h.viewer);
            h.tick.run();h.runAll();verify(h.viewer,never()).hidePlayer(any(),any());verify(h.viewer,never()).showPlayer(any(),any());
            when(h.viewer.hasPermission("essentialsdx.vanish.see")).thenReturn(true);
            h.tick.run();h.runAll();verify(h.viewer).showPlayer(h.plugin,h.target);
            clearInvocations(h.viewer);when(h.viewer.hasPermission("essentialsdx.vanish.see")).thenReturn(false);
            h.tick.run();h.runAll();verify(h.viewer).hidePlayer(h.plugin,h.target);
        }
    }
    @Test void queuedPermissionChecksAreCoalescedAndCloseMakesThemHarmless() throws Exception {
        try(var h=new Harness()) {
            h.tick.run();h.tick.run();
            assertEquals(3,h.tasks.size()); // One viewer check and two existing indicator callbacks.
            verify(h.viewer,never()).hasPermission(anyString());
            h.listener.close();h.runAll();verify(h.viewer,never()).hasPermission(anyString());
        }
    }
    @Test void liveHideSettingChangesAreReconciledAndOfflineViewersAreNotTouched() throws Exception {
        try(var h=new Harness()) {
            h.tick.run();h.runAll();clearInvocations(h.viewer);
            h.file.set("hide-from-tab-and-player-list",false);h.tick.run();h.runAll();
            verify(h.viewer).showPlayer(h.plugin,h.target);
            clearInvocations(h.viewer);when(h.viewer.isOnline()).thenReturn(false);
            h.tick.run();h.runAll();verify(h.viewer,never()).hasPermission(anyString());
        }
    }
    private static class Harness implements AutoCloseable {
        final UUID id=UUID.randomUUID();final Player target=mock(Player.class),viewer=mock(Player.class);
        final UserStateService users=new UserStateService();final YamlConfiguration file=new YamlConfiguration();
        final ConfigurationManager configs=mock(ConfigurationManager.class);final PlatformScheduler scheduler=mock(PlatformScheduler.class);
        final JavaPlugin plugin=mock(JavaPlugin.class);final ArrayDeque<Runnable> tasks=new ArrayDeque<>();
        final org.mockito.MockedStatic<Bukkit> bukkit;final VanishListener listener;final Runnable tick;Runnable lastRetired;
        Harness() {
            when(target.getUniqueId()).thenReturn(id);users.toggleVanish(id);when(configs.file(anyString())).thenReturn(file);
            var viewerId=UUID.randomUUID();when(viewer.getUniqueId()).thenReturn(viewerId);when(viewer.isOnline()).thenReturn(true);
            when(scheduler.runGlobalAtFixedRate(any(),anyLong(),anyLong())).thenReturn(()->{});
            doAnswer(c->{tasks.add(c.getArgument(1));lastRetired=c.getArgument(2);return null;}).when(scheduler).runEntity(any(),any(),any());
            bukkit=mockStatic(Bukkit.class);bukkit.when(()->Bukkit.getPlayer(id)).thenReturn(target);bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(viewer));
            bukkit.when(()->Bukkit.getPlayer(viewerId)).thenReturn(viewer);
            listener=new VanishListener(users,configs,scheduler,mock(MessageService.class),plugin);
            ArgumentCaptor<Runnable> captured=ArgumentCaptor.captor();verify(scheduler).runGlobalAtFixedRate(captured.capture(),anyLong(),anyLong());tick=captured.getValue();
        }
        void runAll(){while(!tasks.isEmpty())tasks.remove().run();}
        public void close(){listener.close();bukkit.close();}
    }
}
