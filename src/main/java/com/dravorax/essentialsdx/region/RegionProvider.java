package com.dravorax.essentialsdx.region;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import org.bukkit.entity.Player;

/** Implemented by a real network adapter; EssentialsDX never guesses external API calls. */
public interface RegionProvider {
    String id();

    boolean available();

    String currentRegion(Player player);

    Set<String> availableRegions();

    boolean isLocal(StoredLocation destination);

    CompletionStage<Boolean> prepareTransfer(Player player, StoredLocation destination);
}

