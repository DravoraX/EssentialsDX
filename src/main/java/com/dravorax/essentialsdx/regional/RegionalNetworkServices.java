package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.DravoraMultiRegionApi;
import com.dravora.multiregion.api.network.NetworkPlayerService;
import com.dravora.multiregion.api.network.RandomTeleportService;
import com.dravora.multiregion.api.network.TeleportRequestService;
import org.bukkit.configuration.ConfigurationSection;

/** API 1.5 capability boundary. The legacy mode never constructs this adapter. */
record RegionalNetworkServices(NetworkPlayerService players, TeleportRequestService requests,
                               RandomTeleportService randomTeleports) {
    static RegionalNetworkServices require(DravoraMultiRegionApi api) {
        var players = api.network();
        var requests = api.teleportRequests();
        var rtp = api.randomTeleports();
        if (players == null || requests == null || rtp == null
                || !players.available() || !requests.available() || !rtp.available()) {
            throw new RegionalApiContract.Unavailable(
                    "Enable network.travel-api in MultiRegionDX and verify network services before enabling network-travel in EssentialsDX.");
        }
        return new RegionalNetworkServices(players, requests, rtp);
    }

    boolean tpaAvailable() { return players.available() && requests.available(); }
    boolean rtpAvailable() { return randomTeleports.available(); }

    RegionalTravel.NetworkRtpSearch rtpSearch(RegionalSettings settings, ConfigurationSection configuration) {
        return new RegionalNetworkRtp(randomTeleports, settings, configuration);
    }
}
