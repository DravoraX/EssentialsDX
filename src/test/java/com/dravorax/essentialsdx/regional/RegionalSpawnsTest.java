package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravora.multiregion.api.DravoraMultiRegionApi;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class RegionalSpawnsTest {
    @Test void commandCanInitializeTheRestoredSessionBeforeTheWorkerPollAndBindsToThatSession() throws Exception {
        var yaml = RegionalSettingsTest.defaults();
        yaml.set("destinations.eu-overworld.enabled", true);
        var settings = RegionalSettings.parse(yaml);
        var card = settings.destinations().get("eu-overworld");
        var actor = mock(Player.class);
        when(actor.getUniqueId()).thenReturn(UUID.randomUUID());
        var scheduler = mock(PlatformScheduler.class);
        doAnswer(task -> { task.<Runnable>getArgument(1).run(); return null; })
                .when(scheduler).runEntity(eq(actor), any(), any());
        var travel = mock(RegionalTravel.class);
        var store = mock(RegionalSpawnStore.class);
        when(store.find(new RegionalSpawnStore.Key(card.id(), false))).thenReturn(Optional.empty());
        var stamp = new AtomicReference<>();
        var activations = new AtomicInteger();
        try (var writes = new PlayerWriteQueue();
             var spawns = new RegionalSpawns(mock(DravoraMultiRegionApi.class), settings, mock(ConfigurationManager.class),
                     scheduler, mock(RegionalPreferences.class), id -> stamp.get(), player -> {
                         assertSame(actor, player);
                         activations.incrementAndGet();
                         stamp.set(new Object());
                     }, writes, store, travel)) {
            spawns.go(actor, "SPAWN", card, () -> true);
            var guard = ArgumentCaptor.forClass(BooleanSupplier.class);
            verify(travel, timeout(3000)).savedSpawn(eq(actor), eq("SPAWN"), eq(card), eq(card.spawn()), guard.capture(), any());
            assertEquals(1, activations.get());
            assertTrue(guard.getValue().getAsBoolean());
            assertSame(stamp.get(), spawns.stamp(actor));
            assertEquals(1, activations.get());
            stamp.set(new Object());
            assertFalse(guard.getValue().getAsBoolean());
        }
    }
}

