package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.model.Dimension;
import com.dravora.multiregion.api.model.LogicalLocation;
import com.dravora.multiregion.api.network.RandomTeleportRequest;
import com.dravora.multiregion.api.network.RandomTeleportService;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import org.bukkit.configuration.ConfigurationSection;

/** API 1.5 dialect, instantiated only after the worker's API version and service checks. */
final class RegionalNetworkRtp implements RegionalTravel.NetworkRtpSearch {
    private static final int MAX_COORDINATE = 30_000_000;
    private final RandomTeleportService service;
    private final RegionalSettings settings;
    private final Map<String, Dimension> dimensions;

    RegionalNetworkRtp(RandomTeleportService service, RegionalSettings settings, ConfigurationSection config) {
        this.service = Objects.requireNonNull(service);
        this.settings = Objects.requireNonNull(settings);
        var configured = new HashMap<String, Dimension>();
        for (var destination : settings.destinations().values()) {
            if (!destination.rtp()) continue;
            var prefix = "destinations." + destination.id() + ".rtp.";
            if (destination.minX() < -MAX_COORDINATE || destination.maxX() > MAX_COORDINATE
                    || destination.minZ() < -MAX_COORDINATE || destination.maxZ() > MAX_COORDINATE) {
                throw new IllegalArgumentException("invalid " + prefix + "bounds: network RTP X/Z must be inside ±30,000,000");
            }
            Object value = config.get(prefix + "dimension", "OVERWORLD");
            try {
                if (!(value instanceof String name)) throw new IllegalArgumentException();
                configured.put(destination.id(), Dimension.valueOf(name.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException invalidDimension) {
                throw new IllegalArgumentException("invalid " + prefix + "dimension: choose OVERWORLD, NETHER or END");
            }
        }
        dimensions = Map.copyOf(configured);
    }

    @Override public boolean available() {
        return service.available();
    }

    @Override public CompletionStage<Optional<LogicalLocation>> find(RegionalSettings.Destination choice, UUID operation) {
        var dimension = dimensions.get(choice.id());
        if (dimension == null || !settings.destinations().get(choice.id()).equals(choice)) {
            throw new IllegalArgumentException("Unknown network RTP destination");
        }
        var request = new RandomTeleportRequest(choice.region(), choice.world(), dimension,
                choice.minX(), choice.maxX(), choice.minZ(), choice.maxZ(), choice.minY(), choice.maxY(),
                settings.attempts(), settings.generate(), "essentialsdx", "ESSENTIALSDX_RTP",
                Map.of("operationId", operation.toString()));
        return service.find(request).thenApply(result -> result.filter(location -> location.dimension() == dimension));
    }
}
