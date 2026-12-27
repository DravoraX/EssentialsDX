package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.dravora.multiregion.api.*;
import com.dravora.multiregion.api.network.NetworkPlayerService;
import com.dravora.multiregion.api.network.RandomTeleportService;
import com.dravora.multiregion.api.network.TeleportRequestService;
import org.junit.jupiter.api.Test;

class RegionalApiContractTest {
    @Test void networkModeRequiresApi15AndAllThreeTravelServices() {
        var api = mock(DravoraMultiRegionApi.class, CALLS_REAL_METHODS);
        when(api.apiVersion()).thenReturn(new ApiVersion(1, 4));
        assertThrows(RegionalApiContract.Unavailable.class, () -> RegionalApiContract.require(api, true));
        verify(api, never()).network();
        verify(api, never()).teleportRequests();
        verify(api, never()).randomTeleports();

        when(api.apiVersion()).thenReturn(new ApiVersion(1, 5));
        assertSame(api, RegionalApiContract.require(api, true));
        assertThrows(RegionalApiContract.Unavailable.class, () -> RegionalNetworkServices.require(api));

        var players = mock(NetworkPlayerService.class);
        var requests = mock(TeleportRequestService.class);
        var rtp = mock(RandomTeleportService.class);
        when(api.network()).thenReturn(players);
        when(api.teleportRequests()).thenReturn(requests);
        when(api.randomTeleports()).thenReturn(rtp);
        when(players.available()).thenReturn(true);
        when(requests.available()).thenReturn(true);
        assertThrows(RegionalApiContract.Unavailable.class, () -> RegionalNetworkServices.require(api));
        when(rtp.available()).thenReturn(true);
        var services = RegionalNetworkServices.require(api);
        assertTrue(services.tpaAvailable());
        assertTrue(services.rtpAvailable());
        when(players.available()).thenReturn(false);
        assertFalse(services.tpaAvailable());
        assertTrue(services.rtpAvailable());
    }

    @Test void missingAndIncompatibleServicesRefuseStartupWithoutStandaloneFallback() {
        assertThrows(IllegalStateException.class, () -> RegionalApiContract.require(null));
        for (ApiVersion version : new ApiVersion[]{new ApiVersion(1,0),new ApiVersion(1,1),new ApiVersion(2,0)}) {
            var api = mock(DravoraMultiRegionApi.class, CALLS_REAL_METHODS); when(api.apiVersion()).thenReturn(version);
            assertThrows(IllegalStateException.class, () -> RegionalApiContract.require(api));
        }
        for (ApiVersion version : new ApiVersion[]{new ApiVersion(1,2),new ApiVersion(1,3)}) {
            var api = mock(DravoraMultiRegionApi.class, CALLS_REAL_METHODS); when(api.apiVersion()).thenReturn(version);
            assertSame(api, RegionalApiContract.require(api));
        }
    }
}
