package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.user.PlayerSpeedRepository;
import com.dravorax.essentialsdx.user.PlayerSpeedRepository.Mode;
import com.dravorax.essentialsdx.user.PlayerSpeedRepository.Speeds;
import com.dravorax.essentialsdx.user.RegionalSpeedStore;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

final class RegionalSpeeds implements PlayerSpeedRepository.SharedStore {
    private final RegionalPreferences ownership;
    private final ConfigurationManager configs;
    private final RegionalLedger ledger;
    private final PlayerWriteQueue writes;

    RegionalSpeeds(RegionalPreferences ownership, ConfigurationManager configs, RegionalLedger ledger, PlayerWriteQueue writes) {
        this.ownership = ownership;
        this.configs = configs;
        this.ledger = ledger;
        this.writes = writes;
    }

    @Override public CompletableFuture<Speeds> load(UUID player) {
        var captured = ownership.authority(player);
        if (captured.isEmpty()) return CompletableFuture.failedFuture(new IllegalStateException("Player session not ready"));
        return writes.submit(player, () -> {
            if (!ownership.authority(player).equals(captured)) throw new IllegalStateException("Player session changed");
            return ledger.transaction(connection -> RegionalSpeedStore.read(connection, player));
        });
    }

    @Override public CompletableFuture<Speeds> change(UUID player, Mode mode, Integer level) {
        var captured = ownership.authority(player);
        if (captured.isEmpty()) return CompletableFuture.failedFuture(new IllegalStateException("Player session not ready"));
        long revision = configs.revision();
        return writes.submit(player, () -> {
            if (configs.revision() != revision || !ownership.authority(player).equals(captured))
                throw new IllegalStateException("Player session or configuration changed");
            return ledger.transaction(connection -> {
                RegionalLedger.fence(connection, player, captured.orElseThrow());
                return RegionalSpeedStore.change(connection, player, mode, level);
            });
        });
    }
}
