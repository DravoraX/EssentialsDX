package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.PlayerProfileRepository;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class NicknameDurableCommandsTest {
    static class Harness {
        final PlayerProfileRepository profiles=mock(PlayerProfileRepository.class);
        final ConfigurationManager configs=mock(ConfigurationManager.class);
        final PlatformScheduler scheduler=mock(PlatformScheduler.class);
        final MessageService messages=mock(MessageService.class);
        final Player player=mock(Player.class);
        final UUID id=UUID.randomUUID();
        final ArrayDeque<Runnable> tasks=new ArrayDeque<>();
        final NicknameCommands commands=new NicknameCommands(profiles,new com.dravorax.essentialsdx.user.UserStateService(),configs,scheduler,messages);
        Harness(){when(player.getUniqueId()).thenReturn(id);when(player.getName()).thenReturn("Fixture");
            when(player.hasPermission(anyString())).thenReturn(true);when(configs.revision()).thenReturn(1L);
            when(configs.file(anyString())).thenReturn(new YamlConfiguration());
            doAnswer(c->{tasks.add(c.getArgument(1));return null;}).when(scheduler).runEntity(eq(player),any(),any());}
        void request(String nickname)throws Exception {
            var method=NicknameCommands.class.getDeclaredMethod("apply",Player.class,String.class,CommandContext.class,String.class,Map.class);
            method.setAccessible(true);method.invoke(commands,player,nickname,new CommandContext(player,"nick",new String[0],messages),"nick.changed",Map.of());
        }
        void drain(){while(!tasks.isEmpty())tasks.removeFirst().run();}
    }
    @Test void permissionRevokedBeforeOwnerAdmissionCannotSave()throws Exception {
        var h=new Harness();h.request("First");when(h.player.hasPermission(anyString())).thenReturn(false);h.drain();
        verify(h.profiles,never()).nicknameDurably(any(),anyString(),any());verify(h.messages).send(h.player,"error.no-permission");
    }
    @Test void reloadBeforeAdmissionCannotSave()throws Exception {
        var h=new Harness();h.request("First");when(h.configs.revision()).thenReturn(2L);h.drain();
        verify(h.profiles,never()).nicknameDurably(any(),anyString(),any());
    }
    @Test void failedWriteNeverAppliesVisualOrSuccess()throws Exception {
        var h=new Harness();when(h.profiles.nicknameDurably(any(),anyString(),any())).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("disk")));
        h.request("First");h.drain();verify(h.player,never()).setDisplayName(anyString());verify(h.messages,never()).send(eq(h.player),eq("nick.changed"),anyMap());
        verify(h.messages).sendRaw(eq(h.player),contains("not confirmed"));
    }
    @Test void delayedVisualCannotRestoreAnOlderCommittedNickname()throws Exception {
        var h=new Harness();var first=new CompletableFuture<Void>();var second=new CompletableFuture<Void>();
        when(h.profiles.nicknameDurably(eq(h.id),eq("Fixture"),eq("First"))).thenReturn(first);
        when(h.profiles.nicknameDurably(eq(h.id),eq("Fixture"),eq("Second"))).thenReturn(second);
        h.request("First");h.request("Second");h.drain();
        when(h.profiles.find(h.id)).thenReturn(Optional.of(new PlayerProfileRepository.Profile(h.id,"Fixture",1,2,3,"Second")));
        first.complete(null);second.complete(null);h.drain();verify(h.player,never()).setDisplayName("First");verify(h.player,times(2)).setDisplayName("Second");
    }
}
