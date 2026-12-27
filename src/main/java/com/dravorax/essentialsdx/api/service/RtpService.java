package com.dravorax.essentialsdx.api.service;

import java.time.Duration;
import java.util.concurrent.CompletionStage;
import org.bukkit.entity.Player;

public interface RtpService {
    CompletionStage<Boolean> randomTeleport(Player player);

    /** Teleports using a configured destination id such as overworld, nether, or end. */
    CompletionStage<Boolean> randomTeleport(Player player, String destinationId);

    Duration remainingCooldown(Player player);
}
