package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.EconomyService;
import com.dravorax.essentialsdx.economy.SqlEconomyLedger;
import com.dravorax.essentialsdx.economy.SqlSaleCoordinator;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import org.bukkit.entity.Player;

/** Couples the shared native sale flow to the worker's fenced, per-player database queue. */
final class RegionalSaleBackend implements SqlSaleCoordinator.Backend {
    private static final String ECONOMY = "modules/economy/config.yml";
    private final ConfigurationManager configs;
    private final RegionalPreferences ownership;
    private final RegionalStaffServices staff;
    private final RegionalSaleStore store;
    private final PlayerWriteQueue writes;
    private final Predicate<Player> admitted;

    RegionalSaleBackend(ConfigurationManager configs, RegionalPreferences ownership,
                        RegionalStaffServices staff, RegionalSaleStore store, PlayerWriteQueue writes,
                        Predicate<Player> admitted) {
        this.configs = configs;
        this.ownership = ownership;
        this.staff = staff;
        this.store = store;
        this.writes = writes;
        this.admitted = admitted;
    }

    @Override
    public SqlSaleCoordinator.SaleSession open(Player player) {
        UUID id = player.getUniqueId();
        var lease = ownership.authority(id).orElse(null);
        Object session = staff.authority(id);
        if (lease == null || session == null || !admitted.test(player)) return null;
        return new SqlSaleCoordinator.SaleSession() {
            @Override public boolean current() {
                return lease.equals(ownership.authority(id).orElse(null)) && session.equals(staff.authority(id));
            }

            @Override public boolean prepare(SqlEconomyLedger.SaleRecord sale) {
                if (!id.equals(sale.playerId())) throw new IllegalArgumentException("Sale owner changed");
                return store.begin(sale, lease, this::current);
            }

            @Override public void cancelUnstarted(UUID sale) {
                store.cancelUnstarted(id, sale, lease);
            }

            @Override public Optional<SqlEconomyLedger.SaleRecord> find(UUID sale) {
                return current() ? store.findSale(id, sale) : Optional.empty();
            }

            @Override public EconomyService.Transaction confirm(UUID sale, boolean checkpointRequired) {
                var policy = configs.file(ECONOMY);
                return store.confirm(id, sale, lease, this::current,
                        new BigDecimal(Objects.requireNonNull(policy.getString("starting-balance", "0"))),
                        new BigDecimal(Objects.requireNonNull(policy.getString("maximum-balance", "1000000000000"))));
            }
        };
    }

    @Override
    public void execute(UUID player, Runnable action, Runnable unavailable) {
        writes.submit(player, () -> { action.run(); return null; })
                .whenComplete((result, failure) -> { if (failure != null) unavailable.run(); });
    }
}
