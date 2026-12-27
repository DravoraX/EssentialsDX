package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.*;

final class RegionalApiContract {
    static final ApiVersion MINIMUM = new ApiVersion(1, 2);
    static final ApiVersion NETWORK_MINIMUM = new ApiVersion(1, 5);

    private RegionalApiContract() { }
    static ApiVersion minimum(boolean networkTravel) {
        return networkTravel ? NETWORK_MINIMUM : MINIMUM;
    }
    static DravoraMultiRegionApi require(DravoraMultiRegionApi service) {
        return require(service, false);
    }
    static DravoraMultiRegionApi require(DravoraMultiRegionApi service, boolean networkTravel) {
        if (service == null) throw new Unavailable("MultiRegionDX did not publish its private API service.");
        try {
            service.requireCompatible(minimum(networkTravel));
        } catch (IllegalStateException incompatible) {
            throw new Unavailable("Install a compatible MultiRegionDX private API " + minimum(networkTravel)
                    + (networkTravel ? " runtime for network-travel.enabled." : " runtime for regional mode."));
        }
        return service;
    }

    static final class Unavailable extends IllegalStateException {
        @java.io.Serial private static final long serialVersionUID = 1L;
        Unavailable(String message) { super(message); }
    }
}
