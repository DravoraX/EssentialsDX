package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.settings.PlayerPreferences;
import com.dravorax.essentialsdx.settings.Preference;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

public final class MessagingCommands {
    private static final Object UNRESTRICTED = new Object();
    private final UserStateService users;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final ConfigurationManager configurations;
    private final Function<UUID, ?> playerAuthority;

    public MessagingCommands(final UserStateService users, final PlatformScheduler scheduler,
                             final MessageService messages, final ConfigurationManager configurations) {
        this(users, scheduler, messages, configurations, id -> UNRESTRICTED);
    }

    /** Only the current worker session may send or receive private messages and spy copies. */
    public MessagingCommands(final UserStateService users, final PlatformScheduler scheduler,
                             final MessageService messages, final ConfigurationManager configurations,
                             final Function<UUID, ?> playerAuthority) {
        this.users = users;
        this.scheduler = scheduler;
        this.messages = messages;
        this.configurations = configurations;
        this.playerAuthority = Objects.requireNonNull(playerAuthority);
    }

    public boolean message(final CommandContext context) {
        if (!configurations.file("modules/messaging/config.yml").getBoolean("private-messages", true)) {
            messages.send(context.sender(), "general.feature-unavailable", Map.of("feature", "Private messaging"));
            return true;
        }
        final Optional<Player> sender = context.player();
        if (sender.isEmpty()) {
            return true;
        }
        if (context.arguments().length < 2) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/msg <player> <message>"));
            return true;
        }
        final Player target = Bukkit.getPlayerExact(context.argument(0));
        if (target == null || !visible(sender.get(), target)) {
            messages.send(context.sender(), "error.player-not-found", Map.of("player", context.argument(0)));
            return true;
        }
        return deliver(sender.get(), target, context.joinedFrom(1));
    }

    public boolean reply(final CommandContext context) {
        if (!configurations.file("modules/messaging/config.yml").getBoolean("private-messages", true)) {
            messages.send(context.sender(), "general.feature-unavailable", Map.of("feature", "Private messaging"));
            return true;
        }
        final Optional<Player> sender = context.player();
        if (sender.isEmpty()) {
            return true;
        }
        if (context.arguments().length == 0) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/reply <message>"));
            return true;
        }
        final Optional<UUID> targetId = users.replyTarget(sender.get().getUniqueId());
        final Player target = targetId.map(Bukkit::getPlayer).orElse(null);
        if (target == null || !visible(sender.get(), target)) {
            messages.send(context.sender(), "messaging.no-reply");
            return true;
        }
        return deliver(sender.get(), target, context.joinedFrom(0), "reply");
    }

    private boolean deliver(final Player sender, final Player target, final String content) {
        return deliver(sender, target, content, "msg");
    }

    private boolean deliver(final Player sender, final Player target, final String content, final String command) {
        final UUID senderId = sender.getUniqueId();
        final UUID targetId = target.getUniqueId();
        final Object senderAuthority = playerAuthority.apply(senderId);
        if (senderAuthority == null) {
            messages.send(sender, "error.action-recheck");
            return true;
        }
        final Object targetAuthority = playerAuthority.apply(targetId);
        if (targetAuthority == null || !visible(sender, target)) {
            messages.send(sender, "error.player-not-found", Map.of("player", target.getName()));
            return true;
        }
        if (!PlayerPreferences.permits(messages, targetId, Preference.MESSAGES) || users.ignores(targetId, senderId)) {
            messages.send(sender, "messaging.blocked");
            return true;
        }
        final String senderName = sender.getName();
        final String targetName = target.getName();
        final var conversation = users.captureConversation(senderId, targetId);
        if (conversation.isEmpty()) {
            messages.send(sender, "error.player-not-found", Map.of("player", targetName));
            return true;
        }
        final var pending = new PendingMessage(conversation.get(), senderAuthority, targetAuthority,
                senderName, targetName, content);
        scheduler.runEntity(target, () -> {
            if (!messageCurrent(pending)) return;
            if (!messagingEnabled(command) || !PlayerPreferences.permits(messages, targetId, Preference.MESSAGES)
                    || users.ignores(targetId, senderId)) {
                respond(sender, senderId, senderAuthority, () -> messages.send(sender, "messaging.blocked"));
                return;
            }
            messages.send(target, "messaging.received", Map.of("player", senderName, "message", content));
            users.rememberConversation(pending.session());
            respond(sender, senderId, senderAuthority, () -> messages.send(sender, "messaging.sent",
                    Map.of("player", targetName, "message", content)));
            notifySpies(pending);
        }, () -> respond(sender, senderId, senderAuthority, () -> messages.send(sender,
                "error.player-not-found", Map.of("player", targetName))));
        return true;
    }

    private boolean messageCurrent(final PendingMessage pending) {
        return users.conversationCurrent(pending.session())
                && pending.senderAuthority().equals(playerAuthority.apply(pending.session().sender()))
                && pending.targetAuthority().equals(playerAuthority.apply(pending.session().recipient()));
    }

    private void respond(final Player sender, final UUID senderId, final Object senderAuthority, final Runnable reply) {
        scheduler.runEntity(sender, () -> {
            if (senderAuthority.equals(playerAuthority.apply(senderId))) reply.run();
        }, () -> { });
    }

    private boolean messagingEnabled(final String command) {
        return configurations.file("modules/messaging/config.yml").getBoolean("enabled", true)
                && configurations.file("modules/messaging/config.yml").getBoolean("private-messages", true)
                && configurations.file("modules/messaging/config.yml").getBoolean("commands." + command, true);
    }

    private void notifySpies(final PendingMessage pending) {
        for (final UUID spyId : users.socialSpies()) {
            if (spyId.equals(pending.session().sender()) || spyId.equals(pending.session().recipient())) {
                continue;
            }
            final Player spy = Bukkit.getPlayer(spyId);
            final Object spyAuthority = playerAuthority.apply(spyId);
            if (spy != null && spyAuthority != null) {
                scheduler.runEntity(spy, () -> {
                    if (spyAuthority.equals(playerAuthority.apply(spyId)) && (spyAuthority == UNRESTRICTED || messageCurrent(pending))
                            && users.socialSpy(spyId) && spy.hasPermission("essentialsdx.command.socialspy")
                            && configurations.file("modules/staff/config.yml").getBoolean("enabled", true)
                            && configurations.file("modules/staff/config.yml").getBoolean("commands.socialspy", true)) {
                        messages.sendRaw(spy, configurations.file("modules/staff/config.yml")
                                        .getString("socialspy-format", "<orange>[Social Spy]</orange> <sender> → <target>: <message>"),
                                Map.of("sender", pending.senderName(), "target", pending.targetName(), "message", pending.content()));
                    }
                }, () -> { });
            }
        }
    }

    public boolean ignore(final CommandContext context) {
        if (!configurations.file("modules/messaging/config.yml").getBoolean("ignore", true)) {
            messages.send(context.sender(), "general.feature-unavailable", Map.of("feature", "Ignore"));
            return true;
        }
        final Optional<Player> player = context.player();
        if (player.isEmpty()) {
            return true;
        }
        if (context.arguments().length != 1) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/ignore <player>"));
            return true;
        }
        final UUID playerId = player.get().getUniqueId();
        if (playerAuthority.apply(playerId) == null) {
            messages.send(context.sender(), "error.action-recheck");
            return true;
        }
        final Player target = Bukkit.getPlayerExact(context.argument(0));
        if (target == null || playerAuthority.apply(target.getUniqueId()) == null || !visible(player.get(), target)) {
            messages.send(context.sender(), "error.player-not-found", Map.of("player", context.argument(0)));
            return true;
        }
        final boolean ignored = users.toggleIgnore(playerId, target.getUniqueId());
        messages.send(context.sender(), ignored ? "messaging.ignored" : "messaging.unignored",
                Map.of("player", target.getName()));
        return true;
    }

    private boolean visible(final Player viewer, final Player target) {
        return viewer.getUniqueId().equals(target.getUniqueId()) || viewer.canSee(target)
                && (!users.vanishProtected(target.getUniqueId()) || viewer.hasPermission("essentialsdx.vanish.see"));
    }

    private record PendingMessage(UserStateService.Conversation session, Object senderAuthority, Object targetAuthority,
                                  String senderName, String targetName, String content) { }
}
