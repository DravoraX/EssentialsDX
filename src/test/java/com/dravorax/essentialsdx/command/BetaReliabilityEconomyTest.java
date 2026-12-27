package com.dravorax.essentialsdx.command;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.junit.jupiter.api.Assertions.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.*;
import com.dravorax.essentialsdx.menu.SellMenuController;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.math.BigDecimal;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class BetaReliabilityEconomyTest {
    @Test void otherBalanceMustNotBeDisclosedAfterReadPermissionRevokedDuringSql() { run(true); }
    @Test void initialOtherBalanceDenialStillBlocksAllQueries() { run(false); }
    private void run(boolean initial) {
        var player=mock(Player.class);var target=mock(Player.class);
        when(player.isOnline()).thenReturn(true);when(player.hasPermission(anyString())).thenReturn(true);
        when(player.hasPermission("essentialsdx.command.balance.others")).thenReturn(initial);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());when(target.getUniqueId()).thenReturn(UUID.randomUUID());when(target.getName()).thenReturn("Target");
        var config=mock(ConfigurationManager.class);when(config.file(anyString())).thenReturn(new YamlConfiguration());
        var scheduler=mock(PlatformScheduler.class);var work=new ArrayDeque<Runnable>();var owner=new ArrayDeque<Runnable>();
        doAnswer(c->{work.add(c.getArgument(0));return null;}).when(scheduler).runAsync(any(Runnable.class));
        doAnswer(c->{owner.add(c.getArgument(1));return null;}).when(scheduler).runEntity(eq(player),any(),any());
        var economy=mock(EconomyService.class);when(economy.requiresAsyncStorage()).thenReturn(true);when(economy.balance(target)).thenReturn(new BigDecimal("123.45"));when(economy.format(any())).thenReturn("$123.45");
        var messages=mock(MessageService.class);var commands=new EconomyCommands(economy,config,scheduler,messages,mock(SellService.class),mock(SellMenuController.class));
        try(var bukkit=mockStatic(Bukkit.class)) {
            bukkit.when(()->Bukkit.getPlayerExact("Target")).thenReturn(target);
            commands.balance(new CommandContext(player,"balance",new String[]{"Target"},messages));
            if(!initial){assertTrue(work.isEmpty());verify(economy,never()).balance(any());return;}
            assertEquals(1,work.size());work.remove().run();assertEquals(1,owner.size());
            when(player.hasPermission("essentialsdx.command.balance.others")).thenReturn(false);owner.remove().run();
            verify(messages,never()).send(eq(player),eq("economy.balance"),anyMap());
        }
    }
}
