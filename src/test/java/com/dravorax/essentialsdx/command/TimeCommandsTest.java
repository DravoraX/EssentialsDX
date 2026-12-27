package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class TimeCommandsTest {
    private static final class Harness implements AutoCloseable {
        final Player actor=mock(Player.class);final World world=mock(World.class),other=mock(World.class);
        final ConfigurationManager configs=mock(ConfigurationManager.class);final YamlConfiguration settings=new YamlConfiguration();
        final PlatformScheduler scheduler=mock(PlatformScheduler.class);final MessageService messages=mock(MessageService.class);
        final AtomicLong revision=new AtomicLong(1),now=new AtomicLong(0);final Map<String,Boolean> permissions=new HashMap<>();
        final Map<String,World> worlds=new HashMap<>();final ArrayDeque<Runnable> tasks=new ArrayDeque<>();
        final org.mockito.MockedStatic<Bukkit> bukkit=mockStatic(Bukkit.class);final TimeCommands commands;
        String phase="actor";
        Harness(){
            when(world.getName()).thenReturn("world");when(other.getName()).thenReturn("other");
            worlds.put("world",world);worlds.put("other",other);when(actor.getWorld()).thenReturn(world);when(actor.isOnline()).thenReturn(true);
            when(configs.file(TimeCommands.FILE)).thenReturn(settings);when(configs.revision()).thenAnswer(c->revision.get());
            when(actor.hasPermission(anyString())).thenAnswer(c->{assertEquals("actor",phase,"Foreign permission-provider access");return permissions.getOrDefault(c.getArgument(0),true);});
            bukkit.when(()->Bukkit.getWorld(anyString())).thenAnswer(c->{assertEquals("global",phase);return worlds.get(c.getArgument(0));});
            doAnswer(c->{Runnable task=c.getArgument(0);tasks.add(()->{phase="global";task.run();});return null;}).when(scheduler).runGlobal(any(),any());
            doAnswer(c->{Runnable task=c.getArgument(1);tasks.add(()->{phase="actor";task.run();});return null;}).when(scheduler).runEntity(eq(actor),any(),any());
            doAnswer(c->{assertEquals("global",phase);return null;}).when(world).setTime(anyLong());
            doAnswer(c->{assertEquals("global",phase);return null;}).when(other).setTime(anyLong());
            commands=new TimeCommands(configs,scheduler,messages,now::get);
        }
        void day(String...args){phase="actor";commands.day(new CommandContext(actor,"day",args,messages));}
        void one(){tasks.remove().run();}
        void drain(){while(!tasks.isEmpty())one();}
        public void close(){bukkit.close();}
    }
    @Test void allThreePresetsMutateOnGlobalAndRespondOnActor(){
        try(var h=new Harness()){
            h.day();h.drain();verify(h.world).setTime(1000);
            h.phase="actor";h.commands.afternoon(new CommandContext(h.actor,"afternoon",new String[0],h.messages));h.drain();verify(h.world).setTime(9000);
            h.phase="actor";h.commands.night(new CommandContext(h.actor,"night",new String[0],h.messages));h.drain();verify(h.world).setTime(13000);
        }
    }
    @Test void basePermissionModuleAndCommandGatesRejectBeforeScheduling(){
        for(String gate:List.of("permission","enabled","commands.day"))try(var h=new Harness()){
            if(gate.equals("permission"))h.permissions.put("essentialsdx.command.day",false);else h.settings.set(gate,false);
            h.day();assertTrue(h.tasks.isEmpty());verify(h.world,never()).setTime(anyLong());
        }
    }
    @Test void otherWorldRequiresExtraPermissionButCurrentExplicitWorldDoesNot(){
        try(var h=new Harness()){
            h.permissions.put("essentialsdx.time.worlds",false);h.day("other");assertTrue(h.tasks.isEmpty());
            h.day("world");h.drain();verify(h.world).setTime(1000);
            h.permissions.put("essentialsdx.time.worlds",true);h.day("other");h.drain();verify(h.other).setTime(1000);
        }
    }
    @Test void permissionRevocationBeforeActorRecheckRejects(){
        try(var h=new Harness()){h.day();h.one();h.permissions.put("essentialsdx.command.day",false);h.drain();verify(h.world,never()).setTime(anyLong());}
    }
    @Test void permissionProviderIsNotCalledFromGlobalEvenAfterAuthorization(){
        try(var h=new Harness()){h.day();h.one();h.one();h.one();verify(h.world).setTime(1000);}
    }
    @Test void reloadStallQuitAndWorldReplacementBeforeCommitReject(){
        for(String change:List.of("revision","module","command","stall","replacement","quit","move"))try(var h=new Harness()){
            h.day();h.one();
            if(change.equals("quit"))when(h.actor.isOnline()).thenReturn(false);
            if(change.equals("move"))when(h.actor.getWorld()).thenReturn(h.other);
            h.one();
            switch(change){case "revision"->h.revision.incrementAndGet();case "module"->h.settings.set("enabled",false);case "command"->h.settings.set("commands.day",false);
                case "stall"->h.now.set(1_000_000_001L);case "replacement"->h.worlds.put("world",mock(World.class));default->{}}
            h.drain();verify(h.world,never()).setTime(anyLong());
        }
    }
    @Test void customTicksAndWorldAllowlistAreHonoured(){
        try(var h=new Harness()){
            h.settings.set("presets.day",6000);h.settings.set("allowed-worlds",List.of("other"));h.day();assertTrue(h.tasks.isEmpty());
            h.day("other");h.drain();verify(h.other).setTime(6000);
        }
    }
    @Test void missingWorldAndBadArgumentsNeverMutate(){
        try(var h=new Harness()){
            h.day("missing");h.drain();verify(h.messages).send(h.actor,"time.world-missing",Map.of("world","missing"));
            h.day("world","extra");h.drain();verify(h.world,never()).setTime(anyLong());
        }
    }
    @Test void consoleRequiresWorldAndNeverSchedulesPlayerAccess(){
        try(var h=new Harness()){
            var console=mock(ConsoleCommandSender.class);when(console.hasPermission(anyString())).thenReturn(true);h.phase="global";
            h.commands.day(new CommandContext(console,"day",new String[0],h.messages));assertTrue(h.tasks.isEmpty());
            h.commands.day(new CommandContext(console,"day",new String[]{"world"},h.messages));h.drain();verify(h.world).setTime(1000);
            verifyNoInteractions(h.actor);
        }
    }
}
