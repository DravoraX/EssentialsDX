package com.dravorax.essentialsdx.command;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.junit.jupiter.api.Assertions.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;


class BetaReliabilityNicknameTest {
    @Test void placeholderCannotIntroduceDisabledGradient() { formatting("<gradient:red:blue>Nickname</gradient>","allow-gradients"); }
    @Test void placeholderCannotIntroduceDefaultGradient() { formatting("<gradient>Nickname</gradient>","allow-gradients"); }
    @Test void placeholderCannotIntroduceRainbowWhenGradientsAreDisabled() { formatting("<rainbow>Nickname</rainbow>","allow-gradients"); }
    @Test void placeholderCannotIntroduceDisabledLegacyColors() { formatting("&cNickname","allow-legacy-colors"); }
    private void formatting(String expansion,String setting) {
        try(var f=new Fixture()) {
            f.nick.set(setting,false);f.expansion=expansion;f.commands.nick(f.context("%audit%"));f.drain();
            verify(f.profiles,never()).nicknameDurably(any(),anyString(),any());
        }
    }
    @Test void globalPlaceholderIntegrationDisabledMustPreventNicknameExpansion() {
        try(var f=new Fixture()) {
            f.integration.set("placeholderapi.enabled",false);f.commands.nick(f.context("%audit%"));f.drain();
            assertEquals(0,f.calls,"global integration switch is ignored by nickname expansion");
        }
    }
    @Test void crossPlayerExpansionMustWaitForTargetOwner() {
        try(var f=new Fixture()) {
            f.bukkit.when(()->Bukkit.getPlayerExact("Other")).thenReturn(f.other);
            f.commands.nick(f.context("Other","%audit%"));
            assertEquals(0,f.calls,"PAPI invoked for a foreign player before any target-owner task");
        }
    }
    @Test void enabledExpansionRunsOnTargetAndCommitsOnce() {
        try(var f=new Fixture()) {
            f.bukkit.when(()->Bukkit.getPlayerExact("Other")).thenReturn(f.other);
            f.commands.nick(f.context("Other","%audit%"));f.tasks.remove().run();
            assertEquals(0,f.calls);f.drain();assertEquals(1,f.calls);
            verify(f.profiles).nicknameDurably(eq(f.other.getUniqueId()),eq("Other"),eq("\u00a7aNickname"));
        }
    }
    @Test void actorRevocationBeforeAdmissionNeverExpandsOrSaves() {
        try(var f=new Fixture()) {
            f.commands.nick(f.context("%audit%"));when(f.player.hasPermission(anyString())).thenReturn(false);f.drain();
            assertEquals(0,f.calls);verifyNoInteractions(f.profiles);
        }
    }
    @Test void rawMixedLegacyMarkupAlsoHonorsPolicy() {
        var policy=new NicknameCommands.NickPolicy(true,true,true,false,32);
        assertNotNull(policy.problem("<bold>&cNickname</bold>"));
        assertNotNull(policy.problem("\u00a7cNickname"));
        assertNull(policy.problem("Normal"));
    }
    static final class Fixture implements AutoCloseable {
        final ConfigurationManager configs=mock(ConfigurationManager.class);final PlayerProfileRepository profiles=mock(PlayerProfileRepository.class);
        final MessageService messages=mock(MessageService.class);final PlatformScheduler scheduler=mock(PlatformScheduler.class);
        final Player player=mock(Player.class),other=mock(Player.class);final YamlConfiguration nick=new YamlConfiguration(),integration=new YamlConfiguration();
        final ArrayDeque<Runnable> tasks=new ArrayDeque<>();final org.mockito.MockedStatic<Bukkit> bukkit=mockStatic(Bukkit.class);
        String expansion="Nickname"; int calls; Player owner;
        final NicknameCommands commands=new NicknameCommands(profiles,new UserStateService(),configs,scheduler,messages,(p,input)->{
            assertSame(p,owner,"placeholder expansion must run on its player owner"); calls++; return expansion;
        });
        Fixture() {
            var manager=mock(PluginManager.class);bukkit.when(Bukkit::getPluginManager).thenReturn(manager);when(manager.isPluginEnabled("PlaceholderAPI")).thenReturn(true);
            when(configs.file(anyString())).thenReturn(nick);when(configs.file("integrations.yml")).thenReturn(integration);when(configs.revision()).thenReturn(1L);
            for(var p:List.of(player,other)){when(p.getUniqueId()).thenReturn(UUID.randomUUID());when(p.getName()).thenReturn(p==player?"Actor":"Other");when(p.isOnline()).thenReturn(true);when(p.hasPermission(anyString())).thenReturn(true);}
            when(messages.legacyUserInput(anyString(),anyBoolean())).thenReturn("§aNickname");
            when(profiles.nicknameDurably(any(),anyString(),any())).thenReturn(CompletableFuture.completedFuture(null));
            doAnswer(c->{Player p=c.getArgument(0); Runnable action=c.getArgument(1);tasks.add(()->{owner=p;try{action.run();}finally{owner=null;}});return null;}).when(scheduler).runEntity(any(),any(),any());
        }
        CommandContext context(String... args){return new CommandContext(player,"nick",args,messages);}
        void drain(){int n=100;while(!tasks.isEmpty()&&n-->0)tasks.remove().run();assertTrue(tasks.isEmpty());}
        public void close(){bukkit.close();}
    }
}
