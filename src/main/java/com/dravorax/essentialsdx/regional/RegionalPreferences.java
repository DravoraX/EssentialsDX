package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.DravoraMultiRegionApi;
import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.settings.PlayerPreferences;
import com.dravorax.essentialsdx.settings.Preference;
import com.dravorax.essentialsdx.settings.RegionalPreferenceStore;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.bukkit.entity.Player;

final class RegionalPreferences implements PlayerPreferences.SharedStore {
    private final DravoraMultiRegionApi api;
    private final String serverId;
    private final ConfigurationManager configs;
    private final RegionalLedger ledger;
    private final PlayerWriteQueue writes;

    RegionalPreferences(DravoraMultiRegionApi api, String serverId, ConfigurationManager configs,
                        RegionalLedger ledger, PlayerWriteQueue writes) {
        this.api = api;
        this.serverId = serverId;
        this.configs = configs;
        this.ledger = ledger;
        this.writes = writes;
    }

    @Override public boolean supports(Preference option) {
        return (option != Preference.PAYMENTS && option != Preference.PAYMENT_NOTICES)
                || configs.file("modules/economy/config.yml").getBoolean("enabled", true);
    }

    boolean authoritative(Player player) {
        return authority(player.getUniqueId()).isPresent();
    }

    Optional<FencedPlayerWrite> authority(UUID id) {
        return api.authority().currentWrite(id).filter(write -> serverId.equals(write.serverId()));
    }

    @Override public CompletableFuture<Map<Preference, Boolean>> load(UUID player) {
        var captured = authority(player);
        if (captured.isEmpty()) return CompletableFuture.failedFuture(new IllegalStateException("Player session not ready"));
        return writes.submit(player, () -> {
            if (!authority(player).equals(captured)) throw new IllegalStateException("Player session changed");
            return ledger.transaction(connection -> RegionalPreferenceStore.read(connection, player));
        });
    }

    @Override public CompletableFuture<PlayerPreferences.SharedChange> change(UUID player, Preference option,
                                                                            boolean expected, boolean next, boolean fallback) {
        var captured = authority(player);
        if (captured.isEmpty()) return CompletableFuture.failedFuture(new IllegalStateException("Player session not ready"));
        long revision = configs.revision();
        return writes.submit(player, () -> {
            if (configs.revision() != revision || !authority(player).equals(captured))
                throw new IllegalStateException("Player session or configuration changed");
            return ledger.transaction(connection -> {
                RegionalLedger.fence(connection, player, captured.orElseThrow());
                if (option == Preference.PAYMENTS) RegionalEconomy.lockPaymentPolicy(connection, player);
                return RegionalPreferenceStore.change(connection, player, option, expected, next, fallback);
            });
        });
    }

    /** Remote requests use the shared row. Local recipient callbacks also recheck the hydrated session. */
    CompletableFuture<Boolean> allowsRequests(UUID player) {
        var config = configs.file(PlayerPreferences.CONFIG);
        if (!config.getBoolean("enabled", true) || !config.getBoolean("options.requests.enabled", true))
            return CompletableFuture.completedFuture(true);
        boolean fallback = config.getBoolean("options.requests.default", true);
        return writes.submit(player, () -> ledger.transaction(connection ->
                RegionalPreferenceStore.read(connection, player).getOrDefault(Preference.REQUESTS, fallback)));
    }

    void hydrate(Player player, PlayerPreferences preferences, PlatformScheduler scheduler, int attempts, Runnable readyAction) {
        if (!player.isOnline()) return;
        if (!authoritative(player)) {
            if (attempts > 1) scheduler.runLaterEntity(player,
                    () -> hydrate(player, preferences, scheduler, attempts - 1, readyAction), () -> { }, 10L);
            return;
        }
        preferences.refresh(player.getUniqueId()).whenComplete((ready, failure) -> {
            if (failure == null && Boolean.TRUE.equals(ready)) {
                scheduler.runEntity(player, () -> { if (authoritative(player)) readyAction.run(); }, () -> { });
            } else if (attempts > 1) scheduler.runLaterEntity(player,
                    () -> hydrate(player, preferences, scheduler, attempts - 1, readyAction), () -> { }, 10L);
        });
    }
}
