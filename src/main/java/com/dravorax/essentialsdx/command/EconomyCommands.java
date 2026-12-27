package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.settings.PlayerPreferences;
import com.dravorax.essentialsdx.settings.Preference;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.EconomyService;
import com.dravorax.essentialsdx.economy.SqlEconomyLedger;
import com.dravorax.essentialsdx.economy.SellService;
import com.dravorax.essentialsdx.menu.SellMenuController;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

public final class EconomyCommands {
    private static final String CONFIG = "modules/economy/config.yml";
    private final EconomyService economy;
    private final ConfigurationManager configurations;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final SellService selling;
    private final SellMenuController sellMenu;
    private final com.dravorax.essentialsdx.menu.BalanceTopMenuController balanceTopMenu;
    private final OfflinePlayerLookup playerLookup;
    private final MutationDispatcher mutations;
    private final ConcurrentHashMap<Payment, Long> confirmations = new ConcurrentHashMap<>();

    @FunctionalInterface public interface MutationDispatcher {
        java.util.concurrent.CompletionStage<EconomyService.Transaction> change(UUID actor, UUID id,
                SqlEconomyLedger.Action action, SqlEconomyLedger.Account source, SqlEconomyLedger.Account target, BigDecimal amount);
    }

    public EconomyCommands(final EconomyService economy, final ConfigurationManager configurations,
                           final PlatformScheduler scheduler, final MessageService messages,
                           final SellService selling, final SellMenuController sellMenu) {
        this(economy, configurations, scheduler, messages, selling, sellMenu, null);
    }

    public EconomyCommands(final EconomyService economy, final ConfigurationManager configurations,
                           final PlatformScheduler scheduler, final MessageService messages, final MutationDispatcher mutations) {
        this(economy, configurations, scheduler, messages, null, null, java.util.Objects.requireNonNull(mutations));
    }

    public EconomyCommands(final EconomyService economy, final ConfigurationManager configurations,
                            final PlatformScheduler scheduler, final MessageService messages,
                            final SellService selling, final SellMenuController sellMenu, final MutationDispatcher mutations) {
        this.economy = economy;
        this.configurations = configurations;
        this.scheduler = scheduler;
        this.messages = messages;
        this.selling = selling;
        this.sellMenu = sellMenu;
        this.mutations = mutations;
        this.balanceTopMenu = new com.dravorax.essentialsdx.menu.BalanceTopMenuController(configurations, messages, scheduler, economy);
        this.playerLookup = new OfflinePlayerLookup(scheduler, configurations, messages);
    }

    public boolean balance(final CommandContext context) {
        final OfflinePlayer target;
        if (context.arguments().length == 0) {
            final Optional<Player> player = context.player();
            if (player.isEmpty()) {
                return true;
            }
            target = player.get();
        } else {
            if (!context.sender().hasPermission("essentialsdx.command.balance.others")) {
                messages.send(context.sender(), "error.no-permission");
                return true;
            }
            playerLookup.resolve(context, context.argument(0), "economy", "balance",
                    "essentialsdx.command.balance.others", true, player -> showBalance(context, player));
            return true;
        }
        showBalance(context, target);
        return true;
    }

    private void showBalance(final CommandContext context, final OfflinePlayer target) {
        economyTask(context, "balance", () -> economy.balance(target), balance ->
                messages.send(context.sender(), "economy.balance", Map.of(
                "player", name(target), "balance", economy.format(balance))));
    }

    public boolean pay(final CommandContext context) {
        final Optional<Player> sender = context.player();
        if (sender.isEmpty()) {
            return true;
        }
        if (context.arguments().length < 2 || context.arguments().length > 3) {
            usage(context, "/pay <player> <amount> [confirm]");
            return true;
        }
        final Optional<BigDecimal> amount = amount(context.argument(1));
        if (amount.isEmpty() || amount.get().compareTo(minimumPayment()) < 0) {
            messages.send(context.sender(), "economy.invalid-amount");
            return true;
        }
        playerLookup.resolve(context, context.argument(0), "economy", "pay", "essentialsdx.command.pay", true,
                target -> payTo(context, sender.get(), target, amount.get()));
        return true;
    }

    private void payTo(final CommandContext context, final Player sender, final OfflinePlayer target,
                       final BigDecimal amount) {
        final UUID recipient = target.getUniqueId();
        if (mutations == null && !PlayerPreferences.permits(messages, recipient, Preference.PAYMENTS)) {
            messages.send(context.sender(), "economy.pay-disabled-by-recipient");
            return;
        }
        final long now = System.nanoTime();
        confirmations.entrySet().removeIf(entry -> entry.getValue() < now);
        final Payment payment = new Payment(sender.getUniqueId(), target.getUniqueId(), amount);
        final boolean confirmed = context.argument(2).equalsIgnoreCase("confirm");
        if (amount.compareTo(confirmationThreshold()) >= 0
                && (!confirmed || confirmations.getOrDefault(payment, 0L) < now)) {
            confirmations.put(payment, now + 15_000_000_000L);
            messages.send(context.sender(), "economy.pay-confirm", Map.of(
                    "player", name(target), "amount", economy.format(amount),
                    "command", "/pay " + name(target) + " " + amount.toPlainString() + " confirm"));
            return;
        }
        confirmations.remove(payment);
        mutate(context, "pay", SqlEconomyLedger.Action.TRANSFER, sender, target, amount,
                () -> PlayerPreferences.permits(messages, recipient, Preference.PAYMENTS)
                        ? economy.transfer(sender, target, amount) : null, result -> {
        if (result == null) {
            messages.send(context.sender(), "economy.pay-disabled-by-recipient");
            return;
        }
        if (!result.successful()) {
            messages.send(context.sender(), "economy.failed", Map.of("reason", result.error()));
            return;
        }
        messages.send(context.sender(), "economy.paid", Map.of(
                "player", name(target), "amount", economy.format(amount),
                "balance", economy.format(result.balance())));
        final Player onlineTarget = target.getPlayer();
        if (onlineTarget != null) {
            final String senderName = sender.getName();
            scheduler.runEntity(onlineTarget, () -> {
                if (PlayerPreferences.permits(messages, recipient, Preference.PAYMENT_NOTICES))
                    messages.send(onlineTarget, "economy.received", Map.of("player", senderName, "amount", economy.format(amount)));
            }, () -> { });
        }
        });
    }

    public boolean eco(final CommandContext context) {
        if (context.arguments().length != 3) {
            usage(context, "/eco <give|take|set> <player> <amount>");
            return true;
        }
        final String action = context.lowerArgument(0);
        final Optional<BigDecimal> amount = amount(context.argument(2));
        if (!(action.equals("give") || action.equals("take") || action.equals("set")) || amount.isEmpty()) {
            usage(context, "/eco <give|take|set> <player> <amount>");
            return true;
        }
        final var kind = action.equals("give") ? SqlEconomyLedger.Action.DEPOSIT
                : action.equals("take") ? SqlEconomyLedger.Action.WITHDRAW : SqlEconomyLedger.Action.SET;
        playerLookup.resolve(context, context.argument(1), "economy", "eco", "essentialsdx.command.eco", mutations != null,
                target -> mutate(context, "eco", kind, target, null, amount.get(), () -> switch (action) {
            case "give" -> economy.deposit(target, amount.get());
            case "take" -> economy.withdraw(target, amount.get());
            default -> economy.set(target, amount.get());
        }, result -> {
            if (!result.successful()) messages.send(context.sender(), "economy.failed", Map.of("reason", result.error()));
            else messages.send(context.sender(), "economy.adjusted", Map.of(
                    "player", name(target), "action", action, "balance", economy.format(result.balance())));
        }));
        return true;
    }

    private void mutate(CommandContext context, String command, SqlEconomyLedger.Action action, OfflinePlayer source,
                        OfflinePlayer target, BigDecimal amount, java.util.function.Supplier<EconomyService.Transaction> local,
                        java.util.function.Consumer<EconomyService.Transaction> reply) {
        if (mutations == null) {
            economyTask(context, command, local, reply);
            return;
        }
        if (!readAccess(context, command) || !(context.sender() instanceof Player
                || context.sender() instanceof org.bukkit.command.ConsoleCommandSender)) {
            messages.send(context.sender(), "error.no-permission");
            return;
        }
        UUID actor = context.sender() instanceof Player player ? player.getUniqueId() : null;
        var from = new SqlEconomyLedger.Account(source.getUniqueId(), source.getName());
        var to = target == null ? null : new SqlEconomyLedger.Account(target.getUniqueId(), target.getName());
        UUID transaction = UUID.randomUUID();
        mutations.change(actor, transaction, action, from, to, amount).whenComplete((result, failure) ->
                respond(context, () -> {
                    if (failure == null && result != null) reply.accept(result);
                    else messages.send(context.sender(), "economy.failed", Map.of("reason",
                            "Check transaction " + transaction + " before retrying."));
                }));
    }

    public boolean balanceTop(final CommandContext context) {
        if (context.arguments().length > 1 || context.arguments().length == 1 && !context.argument(0).equalsIgnoreCase("chat")) {
            usage(context, "/baltop [chat]");
            return true;
        }
        if (context.arguments().length == 0 && context.sender() instanceof Player player
                && configurations.file(com.dravorax.essentialsdx.menu.BalanceTopMenuController.FILE).getBoolean("enabled", true)) {
            balanceTopMenu.open(player);
            return true;
        }
        final int limit = Math.max(1, Math.min(100,
                configurations.file(CONFIG).getInt("baltop-size", 10)));
        economyTask(context, "baltop", () -> economy.top(limit), top -> {
        messages.sendUnprefixed(context.sender(), "economy.top-title", Map.of("provider", economy.providerName()));
        if (top.isEmpty()) {
            messages.send(context.sender(), "economy.top-unavailable");
            return;
        }
        for (int index = 0; index < top.size(); index++) {
            final EconomyService.BalanceEntry entry = top.get(index);
            messages.sendUnprefixed(context.sender(), "economy.top-line", Map.of(
                    "position", index + 1, "player", entry.playerName(),
                    "balance", economy.format(entry.balance())));
        }
        });
        return true;
    }

    public com.dravorax.essentialsdx.menu.BalanceTopMenuController balanceTopMenu() { return balanceTopMenu; }

    public boolean sell(final CommandContext context) {
        final Optional<Player> player = context.player();
        if (player.isEmpty()) {
            return true;
        }
        if (!selling.enabled()) {
            messages.send(context.sender(), "economy.selling-disabled");
            return true;
        }
        if (context.arguments().length == 0
                && configurations.file(CONFIG).getBoolean("selling.open-menu-on-sell", true)) {
            sellMenu.open(player.get());
            return true;
        }
        if (context.arguments().length > 1 || (context.arguments().length == 1
                && !context.argument(0).equalsIgnoreCase("hand"))) {
            usage(context, "/sell [hand]");
            return true;
        }
        return sellStacks(context, player.get(), false);
    }

    public boolean sellAll(final CommandContext context) {
        final Optional<Player> player = context.player();
        if (player.isEmpty()) {
            return true;
        }
        if (!configurations.file(CONFIG).getBoolean("selling.sellall-enabled", true)) {
            messages.send(context.sender(), "economy.selling-disabled");
            return true;
        }
        return sellStacks(context, player.get(), true);
    }

    private boolean sellStacks(final CommandContext context, final Player player, final boolean all) {
        if (!selling.enabled()) {
            messages.send(context.sender(), "economy.selling-disabled");
            return true;
        }
        selling.sellAsync(player, () -> {
            if (all) return java.util.Arrays.stream(player.getInventory().getStorageContents())
                    .filter(java.util.Objects::nonNull).toList();
            return List.of(player.getInventory().getItemInMainHand());
        }, "essentialsdx.command." + (all ? "sellall" : "sell"),
                () -> !all || configurations.file(CONFIG).getBoolean("selling.sellall-enabled", true),
                () -> { }, sale -> {
            if (sale.hasNoItems()) messages.send(context.sender(), "economy.nothing-to-sell");
            else if (!sale.successful()) messages.send(context.sender(), "economy.failed", Map.of("reason", sale.error()));
            else messages.send(context.sender(), "economy.sold", Map.of(
                    "items", sale.items(), "amount", selling.format(sale.total()), "balance", selling.format(sale.balance())));
        });
        return true;
    }

    private <T> void economyTask(final CommandContext context, final String command,
                                 final java.util.function.Supplier<T> operation,
                                 final java.util.function.Consumer<T> response) {
        // Invoked on the sender's entity/global scheduler, including name-lookup callbacks.
        // Permission API calls must not be made from the SQL worker.
        if (!readAccess(context, command)) {
            messages.send(context.sender(), "error.no-permission");
            return;
        }
        final Runnable task = () -> {
            try {
                if (!configurations.file(CONFIG).getBoolean("enabled", true)
                        || !configurations.file(CONFIG).getBoolean("commands." + command, true))
                    throw new IllegalStateException("Permission, connection, or economy module state changed.");
                T value = operation.get();
                respond(context, () -> {
                    // Reauthorize disclosures on the actor owner, never the SQL worker.
                    // A committed mutation still receives its acknowledgement.
                    if ((command.equals("balance") || command.equals("baltop")) && !readAccess(context, command)) {
                        messages.send(context.sender(), "error.no-permission");
                        return;
                    }
                    response.accept(value);
                });
            } catch (RuntimeException failure) {
                respond(context, () -> messages.send(context.sender(), "economy.failed", Map.of("reason",
                        failure.getMessage() == null ? "Economy operation failed." : failure.getMessage())));
            }
        };
        if (economy.requiresAsyncStorage() || command.equals("baltop") && economy.requiresAsyncLeaderboard()) scheduler.runAsync(task);
        else task.run(); // External Vault providers may require the original entity/main thread.
    }

    private boolean readAccess(final CommandContext context, final String command) {
        return configurations.file(CONFIG).getBoolean("enabled", true)
                && configurations.file(CONFIG).getBoolean("commands." + command, true)
                && context.sender().hasPermission("essentialsdx.command." + command)
                && (!(context.sender() instanceof Player player) || player.isOnline())
                && (!command.equals("balance") || context.arguments().length == 0
                || context.sender().hasPermission("essentialsdx.command.balance.others"));
    }

    private void respond(final CommandContext context, final Runnable action) {
        if (context.sender() instanceof Player player) scheduler.runEntity(player, action, () -> { });
        else scheduler.runGlobal(action);
    }

    private Optional<BigDecimal> amount(final String raw) {
        return parseAmount(raw, decimals());
    }

    /** Reject compact exponent bombs before setScale can allocate a huge power of ten. */
    static Optional<BigDecimal> parseAmount(final String raw, final int decimalPlaces) {
        if (raw == null || raw.isEmpty() || raw.length() > 128 || decimalPlaces < 0 || decimalPlaces > 8) {
            return Optional.empty();
        }
        try {
            final int power = switch (Character.toLowerCase(raw.charAt(raw.length() - 1))) {
                case 'k' -> 3;
                case 'm' -> 6;
                case 'b' -> 9;
                case 't' -> 12;
                default -> 0;
            };
            final BigDecimal base = new BigDecimal(power == 0 ? raw : raw.substring(0, raw.length() - 1));
            // Bound the unexpanded input BEFORE multiplying or rounding (including zero).
            if (base.scale() < -30 || base.scale() > 128 || base.precision() > 128) return Optional.empty();
            final BigDecimal input = base.scaleByPowerOfTen(power);
            final long integerDigits = (long) input.precision() - input.scale();
            if (input.signum() < 0 || input.precision() > 128 || integerDigits > 30
                    || input.scale() < -30 || input.scale() > 128) return Optional.empty();
            final BigDecimal parsed = input.setScale(decimalPlaces, RoundingMode.HALF_UP);
            return (long) parsed.precision() - parsed.scale() <= 30 ? Optional.of(parsed) : Optional.empty();
        } catch (final NumberFormatException | ArithmeticException exception) {
            return Optional.empty();
        }
    }

    private BigDecimal minimumPayment() {
        return configuredDecimal("minimum-payment", "0.01");
    }

    private BigDecimal confirmationThreshold() {
        return configuredDecimal("payment-confirm-above", "10000");
    }

    private BigDecimal configuredDecimal(final String path, final String fallback) {
        try {
            return new BigDecimal(configurations.file(CONFIG).getString(path, fallback));
        } catch (final NumberFormatException exception) {
            return new BigDecimal(fallback);
        }
    }

    private int decimals() {
        return Math.max(0, Math.min(8, configurations.file(CONFIG).getInt("decimal-places", 2)));
    }

    private static String name(final OfflinePlayer player) {
        return player.getName() == null ? player.getUniqueId().toString() : player.getName();
    }

    private void usage(final CommandContext context, final String usage) {
        messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", usage));
    }

    private record Payment(UUID sender, UUID recipient, BigDecimal amount) { }
}
