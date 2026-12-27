import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.plugin.java.JavaPlugin;

/** Native classic-Vault consumer, compiled independently. Disposable local fixtures only. */
public final class EdxVaultProbe extends JavaPlugin {
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicBoolean busy = new AtomicBoolean();

    @Override public void onEnable() {
        if (!getServer().getIp().equals("127.0.0.1") || (getServer().getPort() != 25579 && getServer().getPort() != 25580)) {
            getLogger().severe("Disposable loopback fixture required; disabling probe.");
            getServer().getPluginManager().disablePlugin(this);
        }
    }
    @Override public void onDisable() { workers.shutdown(); }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof ConsoleCommandSender) || args.length != 1 || !args[0].equals("run")) return true;
        if (!busy.compareAndSet(false, true)) { getLogger().warning("Probe already running"); return true; }
        // Existing disposable DXRegion2. UUID calls must not fall back to name lookups.
        final OfflinePlayer account = Bukkit.getOfflinePlayer(UUID.fromString("350f43d8-fbab-30ea-bc53-56ce4e1a1338"));
        final var registration = getServer().getServicesManager().getRegistration(Economy.class);
        if (registration == null) { busy.set(false); getLogger().severe("VAULT_PROBE_FAIL: no Economy service"); return true; }
        final Economy provider = registration.getProvider();
        // Vault is synchronous by contract; run this database-only consumer off tick threads.
        workers.execute(() -> {
            try {
                require(provider.isEnabled() && provider.getName().equals("EssentialsDX"), "Wrong provider");
                double before = provider.getBalance(account);
                require(provider.hasAccount(account) && provider.createPlayerAccount(account), "Account lookup");
                var credit = provider.depositPlayer(account, 1.23);
                require(credit.transactionSuccess(), "Deposit failed");
                near(provider.getBalance(account), before + 1.23, "Deposit balance");
                require(provider.has(account, 1.23), "has balance");
                var debit = provider.withdrawPlayer(account, 1.23);
                require(debit.transactionSuccess(), "Withdraw failed");
                near(provider.getBalance(account), before, "Restored balance");
                for (double invalid : new double[]{-1, Double.NaN, Double.POSITIVE_INFINITY}) {
                    require(!provider.depositPlayer(account, invalid).transactionSuccess(), "Invalid deposit accepted");
                    require(!provider.withdrawPlayer(account, invalid).transactionSuccess(), "Invalid withdrawal accepted");
                }
                near(provider.getBalance(account), before, "Invalid inputs changed balance");
                require(!provider.hasBankSupport(), "Unexpected bank support");
                require(!provider.bankDeposit("edx_test_nonexistent", 1).transactionSuccess(), "Unsupported bank accepted");
                near(provider.getBalance(account, "world"), before, "World overload balance");
                getLogger().info("VAULT_PROBE_PASS provider=" + provider.getName() + " balance=" + before
                        + " checks=registration,uuid-account,decimal-deposit,decimal-withdraw,invalid-amounts,bank-denial,world-overload");
            } catch (Throwable failure) {
                getLogger().log(java.util.logging.Level.SEVERE, "VAULT_PROBE_FAIL; inspect disposable DXRegion2 before any retry", failure);
            } finally { busy.set(false); }
        });
        return true;
    }
    private static void require(boolean condition, String reason) { if (!condition) throw new AssertionError(reason); }
    private static void near(double actual, double expected, String reason) { require(Math.abs(actual - expected) < 0.000001, reason); }
}
