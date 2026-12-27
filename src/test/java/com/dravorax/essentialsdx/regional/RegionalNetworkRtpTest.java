package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.dravora.multiregion.api.model.Dimension;
import com.dravora.multiregion.api.model.LogicalLocation;
import com.dravora.multiregion.api.network.RandomTeleportRequest;
import com.dravora.multiregion.api.network.RandomTeleportService;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class RegionalNetworkRtpTest {
    @Test void explicitDimensionAndConfiguredBoundsAndBudgetReachTheOwningWorker() throws Exception {
        var config = RegionalSettingsTest.defaults();
        config.set("destinations.eu-overworld.enabled", true);
        config.set("destinations.eu-overworld.rtp.dimension", "nether");
        config.set("rtp.maximum-attempts", 41);
        config.set("rtp.generate-chunks", true);
        var settings = RegionalSettings.parse(config);
        var service = mock(RandomTeleportService.class);
        when(service.available()).thenReturn(true);
        var found = new LogicalLocation("survival", -160.5, 65, 8.5, 0, 0, Dimension.NETHER);
        when(service.find(any())).thenReturn(CompletableFuture.completedFuture(Optional.of(found)));
        var finder = new RegionalNetworkRtp(service, settings, config);
        var operation = UUID.randomUUID();
        var choice = settings.destinations().get("eu-overworld");

        assertTrue(finder.available());
        assertEquals(Optional.of(found), finder.find(choice, operation).toCompletableFuture().join());
        var request = ArgumentCaptor.forClass(RandomTeleportRequest.class);
        verify(service).find(request.capture());
        assertEquals(new RandomTeleportRequest(choice.region(), choice.world(), Dimension.NETHER,
                choice.minX(), choice.maxX(), choice.minZ(), choice.maxZ(), choice.minY(), choice.maxY(),
                41, true, "essentialsdx", "ESSENTIALSDX_RTP", java.util.Map.of("operationId", operation.toString())),
                request.getValue());
        verify(service, never()).teleport(any(), any());
    }

    @Test void resultFromAnUnrequestedDimensionFailsEvenInTheSameLogicalWorld() throws Exception {
        var config = RegionalSettingsTest.defaults();
        config.set("destinations.eu-overworld.enabled", true);
        var settings = RegionalSettings.parse(config);
        var service = mock(RandomTeleportService.class);
        var wrongDimension = new LogicalLocation("survival", -160.5, 65, 8.5, 0, 0, Dimension.END);
        when(service.find(any())).thenReturn(CompletableFuture.completedFuture(Optional.of(wrongDimension)));
        var result = new RegionalNetworkRtp(service, settings, config)
                .find(settings.destinations().get("eu-overworld"), UUID.randomUUID());
        assertTrue(result.toCompletableFuture().join().isEmpty());
        verify(service).find(argThat(request -> request.dimension() == Dimension.OVERWORLD));
    }

    @Test void startupRejectsIncompatibleCoordinateRangeAndInvalidDimension() throws Exception {
        var config = RegionalSettingsTest.defaults();
        config.set("destinations.eu-overworld.enabled", true);
        var service = mock(RandomTeleportService.class);
        config.set("destinations.eu-overworld.rtp.min-x", -31_000_000);
        var outside = RegionalSettings.parse(config);
        assertTrue(assertThrows(IllegalArgumentException.class, () -> new RegionalNetworkRtp(service, outside, config))
                .getMessage().contains("destinations.eu-overworld.rtp.bounds"));
        config.set("destinations.eu-overworld.rtp.min-x", -2000);
        config.set("destinations.eu-overworld.rtp.dimension", 9);
        var properBounds = RegionalSettings.parse(config);
        assertTrue(assertThrows(IllegalArgumentException.class, () -> new RegionalNetworkRtp(service, properBounds, config))
                .getMessage().contains("destinations.eu-overworld.rtp.dimension"));
    }
}
