package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Checks a permission provider on the actor's owner, then mutates only on the target's owner. */
final class AuthorizedTargetAction {
    private AuthorizedTargetAction() { }

    static void dispatch(PlatformScheduler scheduler, CommandSender sender, Player target, String command,
                         BooleanSupplier enabled, Runnable action, Runnable denied) {
        dispatch(scheduler, sender, target, command, enabled, action, denied, System::nanoTime);
    }

    static void dispatch(PlatformScheduler scheduler, CommandSender sender, Player target, String command,
                         BooleanSupplier enabled, Runnable action, Runnable denied, LongSupplier clock) {
        dispatchAuthorized(scheduler, sender, target, () -> TargetPermissions.allowed(sender, target, command),
                enabled, action, denied, clock);
    }

    /** Capture permission-sensitive input on the actor, then use it only on the target owner. */
    static void dispatchPrepared(PlatformScheduler scheduler, CommandSender sender, Player target, String command,
                                 BooleanSupplier enabled, java.util.function.Supplier<Runnable> prepare, Runnable denied) {
        onActor(scheduler, sender, () -> {
            if (!enabled.getAsBoolean() || !TargetPermissions.allowed(sender, target, command)) { denied.run(); return; }
            final Runnable action = prepare.get();
            if (action == null) return; // Preparation already explained invalid input on the actor owner.
            if (sender == target) { action.run(); return; }
            final long expires = System.nanoTime() + 1_000_000_000L;
            scheduler.runEntity(target, () -> {
                if (System.nanoTime() - expires >= 0 || !enabled.getAsBoolean()) {
                    onActor(scheduler, sender, denied); return;
                }
                action.run();
            }, () -> { });
        });
    }

    /** Staff commands whose documented base permission already authorizes a remote target. */
    static void dispatchWithPermission(PlatformScheduler scheduler, CommandSender sender, Player target,
                                       String permission, BooleanSupplier enabled, Runnable action, Runnable denied) {
        dispatchAuthorized(scheduler, sender, target, () -> sender.hasPermission(permission),
                enabled, action, denied, System::nanoTime);
    }

    private static void dispatchAuthorized(PlatformScheduler scheduler, CommandSender sender, Player target,
                                           BooleanSupplier authorized, BooleanSupplier enabled,
                                           Runnable action, Runnable denied, LongSupplier clock) {
        Runnable report = () -> onActor(scheduler, sender, denied);
        onActor(scheduler, sender, () -> {
            if (!enabled.getAsBoolean() || !authorized.getAsBoolean()) { denied.run(); return; }
            if (sender == target) { action.run(); return; }
            long expires = clock.getAsLong() + 1_000_000_000L;
            scheduler.runEntity(target, () -> {
                // Never call sender.hasPermission/isOnline from this other player's Folia region.
                // A stalled target must not apply an old authorization minutes later.
                if (clock.getAsLong() - expires >= 0 || !enabled.getAsBoolean()) { report.run(); return; }
                action.run();
            }, () -> { });
        });
    }

    private static void onActor(PlatformScheduler scheduler, CommandSender sender, Runnable action) {
        if (sender instanceof Player player) scheduler.runEntity(player, action, () -> { });
        else scheduler.runGlobal(action, () -> { });
    }
}
