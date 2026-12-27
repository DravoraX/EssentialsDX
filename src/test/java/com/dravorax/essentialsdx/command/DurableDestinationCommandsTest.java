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
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.storage.LocationRepository;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class DurableDestinationCommandsTest {
    final Player player = mock(Player.class);
    // Bukkit Location keeps only a weak world reference; retain the fixture world.
    final World world = mock(World.class);
    final WarpService warps = mock(WarpService.class);
    final LocationRepository repository = mock(LocationRepository.class);
    final PlatformScheduler scheduler = mock(PlatformScheduler.class);
    final MessageService messages = mock(MessageService.class);
    final RegionProviderRegistry regions = mock(RegionProviderRegistry.class, RETURNS_DEEP_STUBS);
    final List<Runnable> replies = new ArrayList<>();
    final StoredLocation stored = new StoredLocation("world", 10, 80, 20, 0, 0, null, null);
    final DestinationCommands commands = new DestinationCommands(mock(HomeService.class), mock(DefaultHomeService.class),
            warps, repository, mock(TeleportCoordinator.class), mock(RtpService.class), mock(UserStateService.class),
            regions, mock(MenuController.class), messages, mock(ConfigurationManager.class), scheduler);

    DurableDestinationCommandsTest() {
        when(world.getName()).thenReturn("world");
        when(player.getLocation()).thenReturn(new Location(world, 10, 80, 20));
        when(regions.active().currentRegion(player)).thenReturn(null);
        doAnswer(call -> { replies.add(call.getArgument(1)); return null; }).when(scheduler).runEntity(eq(player), any(), any());
        doAnswer(call -> { replies.add(call.getArgument(0)); return null; }).when(scheduler).runGlobal(any());
    }

    CommandContext context(String label, String... args) { return new CommandContext(player, label, args, messages); }

    @Test void warpSuccessWaitsForCommitAndEntityThread() {
        var save = new CompletableFuture<LocationRepository.DestinationChange>();
        when(repository.setWarpDurably("market", stored)).thenReturn(save);
        commands.setWarp(context("setwarp", "market")); verifyNoInteractions(messages);
        save.complete(LocationRepository.DestinationChange.CREATED); verifyNoInteractions(messages);
        replies.removeFirst().run(); verify(messages).send(player, "warps.set", Map.of("warp", "market"));
        verify(messages).sound(player, "success", .55f, 1.35f); verify(warps, never()).set(any(), any());
    }

    @Test void warpFailureHasNoSuccessSoundOrMessage() {
        when(repository.setWarpDurably("market", stored)).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("disk full")));
        commands.setWarp(context("setwarp", "market")); replies.removeFirst().run();
        verify(messages).send(player, "warps.save-failed"); verify(messages, never()).sound(any(), anyString(), anyFloat(), anyFloat());
        verify(messages, never()).send(eq(player), eq("warps.set"), anyMap());
    }

    @Test void invalidWarpDoesNotCaptureOrPersistLocation() {
        clearInvocations(player);
        commands.setWarp(context("setwarp", "bad.name")); verify(messages).send(player, "warps.invalid-name");
        verify(player, never()).getLocation(); verifyNoInteractions(repository);
    }

    @Test void consoleDeletionUsesReviewedLocationAndGlobalReply() {
        var console = mock(CommandSender.class); when(warps.find("market")).thenReturn(Optional.of(stored));
        var save = new CompletableFuture<LocationRepository.DestinationChange>();
        when(repository.removeWarpDurably("market", stored)).thenReturn(save);
        commands.deleteWarp(new CommandContext(console, "delwarp", new String[]{"market"}, messages));
        verifyNoInteractions(messages); save.complete(LocationRepository.DestinationChange.REMOVED); verifyNoInteractions(messages);
        replies.removeFirst().run(); verify(messages).send(console, "warps.deleted", Map.of("warp", "market"));
        verify(scheduler, never()).runEntity(any(), any(), any()); verify(warps, never()).delete(any());
    }

    @Test void staleDeleteDoesNotReportRemoval() {
        when(warps.find("market")).thenReturn(Optional.of(stored));
        when(repository.removeWarpDurably("market", stored)).thenReturn(CompletableFuture.completedFuture(LocationRepository.DestinationChange.CONFLICT));
        commands.deleteWarp(context("delwarp", "market")); replies.removeFirst().run();
        verify(messages).send(player, "warps.changed", Map.of("warp", "market"));
        verify(messages, never()).send(eq(player), eq("warps.deleted"), anyMap());
    }

    @Test void bothSpawnsWaitForDurableSave() {
        for (boolean first : List.of(false, true)) {
            var save = new CompletableFuture<LocationRepository.DestinationChange>();
            when(repository.setSpawnDurably(stored, first)).thenReturn(save);
            if (first) commands.setFirstSpawn(context("setfirstspawn")); else commands.setSpawn(context("setspawn"));
            verifyNoInteractions(messages); assertTrue(replies.isEmpty());
            save.complete(LocationRepository.DestinationChange.UPDATED); verifyNoInteractions(messages);
            replies.removeFirst().run(); verify(messages).send(player, first ? "spawn.first-set" : "spawn.set");
            clearInvocations(messages);
        }
        verify(repository, never()).spawn(any()); verify(repository, never()).firstSpawn(any());
    }

    @Test void failedSpawnKeepsSuccessFeedbackSilent() {
        when(repository.setSpawnDurably(stored, true)).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("disk full")));
        commands.setFirstSpawn(context("setfirstspawn")); replies.removeFirst().run();
        verify(messages).send(player, "spawn.save-failed"); verify(messages, never()).send(player, "spawn.first-set");
        verify(messages, never()).sound(any(), anyString(), anyFloat(), anyFloat());
    }
}
