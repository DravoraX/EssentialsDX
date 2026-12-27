package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.api.service.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.home.DefaultHomeService;
import com.dravorax.essentialsdx.menu.MenuController;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.storage.LocationRepository;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Exercises the production installer, not an independently invented completion policy. */
class WarpSuggestionsTest {
    static final class Harness {
        final Player player=mock(Player.class);
        final MessageService messages=mock(MessageService.class);
        final Map<String,Boolean> permissions=new HashMap<>();
        final Map<String,StoredLocation> saved=new LinkedHashMap<>();
        final AtomicReference<YamlConfiguration> menu=new AtomicReference<>(new YamlConfiguration());
        final CommandSuggestions travel,delete;
        Harness() {
            var config=mock(ConfigurationManager.class);
            when(config.file("modules/warps/menu.yml")).thenAnswer(c->menu.get());
            when(player.hasPermission(anyString())).thenAnswer(c->permissions.getOrDefault(c.getArgument(0),false));
            var homes=mock(HomeService.class);var warps=mock(WarpService.class);
            when(warps.list()).thenAnswer(c->new LinkedHashMap<>(saved));
            for(String name:List.of("public","vip","disabled","unlisted"))
                saved.put(name,new StoredLocation("world",1,80,2,0,0,null,null));
            menu.get().set("destinations.public.enabled",true);
            menu.get().set("destinations.vip.permission","warp.vip");
            menu.get().set("destinations.disabled.enabled",false);
            var destinations=new DestinationCommands(homes,mock(DefaultHomeService.class),warps,
                    mock(LocationRepository.class),mock(TeleportCoordinator.class),mock(RtpService.class),
                    mock(UserStateService.class),mock(RegionProviderRegistry.class),mock(MenuController.class),messages,config,
                    mock(com.dravorax.essentialsdx.platform.PlatformScheduler.class));
            var registry=mock(CommandRegistry.class);
            CommandInstaller.install(registry,mock(AdminCommands.class),destinations,mock(TpaCommands.class),
                    mock(MessagingCommands.class),mock(UtilityCommands.class),mock(SpeedCommands.class),
                    mock(ItemCommands.class),mock(EconomyCommands.class),mock(WorkstationCommands.class),
                    mock(com.dravorax.essentialsdx.menu.KitMenuController.class),mock(ModerationCommands.class),
                    mock(PlayerCommands.class),mock(NicknameCommands.class),mock(StaffCommands.class),
                    mock(com.dravorax.essentialsdx.afk.AfkManager.class),mock(HubCommands.class),mock(NetworkCommands.class),homes,warps);
            var callback=ArgumentCaptor.forClass(CommandSuggestions.class);
            verify(registry).register(eq("warp"),eq("essentialsdx.command.warp"),eq(Module.WARPS),any(CommandAction.class),callback.capture());
            travel=callback.getValue();
            verify(registry).register(eq("delwarp"),eq("essentialsdx.command.delwarp"),eq(Module.WARPS),any(CommandAction.class),callback.capture());
            delete=callback.getValue();
        }
        CommandContext context(String command,String... args){return new CommandContext(player,command,args,messages);}
    }

    @Test void installedTravelCompletionDoesNotAdvertiseLockedOrDisabledDestinations() {
        var h=new Harness();
        for(boolean hideLocked:List.of(true,false)) {
            h.menu.get().set("hide-locked",hideLocked);
            assertEquals(List.of("public","unlisted"),h.travel.suggest(h.context("warp","")));
        }
    }
    @Test void completionHonoursCuratedMenusButAdministrativeDeletionCanStillFindEveryWarp() {
        var h=new Harness();h.menu.get().set("show-unlisted",false);
        assertEquals(List.of("public"),h.travel.suggest(h.context("warp")));
        assertEquals(List.of("public","vip","disabled","unlisted"),h.delete.suggest(h.context("delwarp","")));
    }
    @Test void permissionsConfigurationReloadAndLibraryChangesAreReadForEveryRequest() {
        var h=new Harness();assertEquals(List.of("public","unlisted"),h.travel.suggest(h.context("warp")));
        h.permissions.put("warp.vip",true);
        assertEquals(List.of("public","vip","unlisted"),h.travel.suggest(h.context("warp")));
        var replacement=new YamlConfiguration();replacement.set("destinations.public.enabled",false);
        replacement.set("destinations.disabled.enabled",false);replacement.set("destinations.vip.permission","warp.vip");
        h.menu.set(replacement);h.saved.remove("unlisted");
        assertEquals(List.of("vip"),h.travel.suggest(h.context("warp")));
        h.permissions.put("warp.vip",false);assertTrue(h.travel.suggest(h.context("warp")).isEmpty());
    }
    @Test void oneCompletionUsesOneConfigurationSnapshotEvenIfPublicationOccursDuringPermissionLookup() {
        var h=new Harness();var replacement=new YamlConfiguration();replacement.set("show-unlisted",false);
        when(h.player.hasPermission("warp.vip")).thenAnswer(c->{h.menu.set(replacement);return true;});
        assertEquals(List.of("public","vip","unlisted"),h.travel.suggest(h.context("warp")));
        assertTrue(h.travel.suggest(h.context("warp")).isEmpty());
    }
    @Test void extraArgumentsCannotEnumerateAnyMoreNames() {
        var h=new Harness();
        assertTrue(h.travel.suggest(h.context("warp","public","extra")).isEmpty());
        assertTrue(h.delete.suggest(h.context("delwarp","public","extra")).isEmpty());
    }
}
