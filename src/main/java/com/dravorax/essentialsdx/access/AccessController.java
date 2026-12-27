package com.dravorax.essentialsdx.access;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.DurationParser;
import com.dravorax.essentialsdx.moderation.PunishmentPolicy;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletionStage;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;

/** Policy changes are durable before acknowledgements. No permission-provider calls on async login. */
public final class AccessController implements Listener {
    public static final String MAINTENANCE = "modules/maintenance/config.yml", IP_BANS = "modules/ipbans/config.yml";
    private final AccessRepository repository;
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    public AccessController(AccessRepository repository, ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages) {
        this.repository = repository; this.configs = configs; this.scheduler = scheduler; this.messages = messages;
    }
    private boolean enabled(String file, String command) {
        return configs.file(file).getBoolean("enabled", true) && configs.file(file).getBoolean("commands." + command, true);
    }
    private record ConfigAllows(org.bukkit.configuration.file.YamlConfiguration source,Set<String> uuids,Set<String> names) { }
    private volatile ConfigAllows configAllows;
    private ConfigAllows configuredAllows() {
        var file=configs.file(MAINTENANCE);var cached=configAllows;
        if(cached!=null&&cached.source()==file)return cached;
        Set<String> names=new HashSet<>();file.getStringList("allowed-names").forEach(name->names.add(name.toLowerCase(Locale.ROOT)));
        cached=new ConfigAllows(file,Set.copyOf(file.getStringList("allowed-uuids")),Set.copyOf(names));configAllows=cached;return cached;
    }
    private boolean allowed(UUID id,String name) {
        var configured=configuredAllows();String key=name==null?"":name.toLowerCase(Locale.ROOT);
        return repository.maintenance().allowed().contains(id)
                || repository.maintenance().names().contains(key) || configured.uuids().contains(id.toString())
                || configured.names().contains(key);
    }
    private String denial(UUID id,String name, byte[] address) {
        if (configs.file(IP_BANS).getBoolean("enabled", true)) {
            var ban = repository.banned(address, System.currentTimeMillis());
            if (ban.isPresent()) return messages.legacy(configs.file(IP_BANS).getString("login-message",
                    "<red>Connection blocked.</red><newline><gray>Reference: <reference></gray>"), Map.of("reference", ban.get().id()));
        }
        var state = repository.maintenance();
        if (configs.file(MAINTENANCE).getBoolean("enabled", true) && state.active() && !allowed(id,name))
            return messages.legacy(configs.file(MAINTENANCE).getString("login-message",
                    "<orange>Mᴀɪɴᴛᴇɴᴀɴᴄᴇ</orange><newline><gray><reason></gray>"), Map.of("reason", state.reason()));
        return null;
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onLogin(AsyncPlayerPreLoginEvent event) {
        String reason = denial(event.getUniqueId(),event.getName(), event.getAddress().getAddress());
        if (reason != null) event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, reason);
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoin(PlayerJoinEvent event) {
        // Recheck policies committed after pre-login. Never override another plugin's rejection.
        var player = event.getPlayer(); var address = player.getAddress();
        if (address == null || address.getAddress() == null) return;
        String reason = denial(player.getUniqueId(),player.getName(), address.getAddress().getAddress());
        if (reason != null) { event.setJoinMessage(null); player.kickPlayer(reason); }
    }
    private void reply(CommandSender sender, String text) {
        Runnable send = () -> messages.sendRaw(sender, "<#67E8F9>EDX</#67E8F9> <dark_gray>»</dark_gray> <gray><message></gray>", Map.of("message", text));
        if (sender instanceof Player player) scheduler.runEntity(player, send, () -> { }); else scheduler.runGlobal(send);
    }
    private String actor(CommandSender sender) {
        return sender instanceof Player player ? player.getUniqueId() + ":" + player.getName() : "CONSOLE:" + sender.getName();
    }
    private void respond(CommandSender sender, CompletionStage<?> result, String success) {
        result.whenComplete((ignored, failure) -> reply(sender, failure == null ? success :
                "Change not confirmed. " + (failure.getCause() == null ? failure.getMessage() : failure.getCause().getMessage())));
    }
    public boolean maintenance(CommandContext context) {
        var sender = context.sender();
        if (!enabled(MAINTENANCE, "maintenance") || !sender.hasPermission("essentialsdx.command.maintenance")) { messages.send(sender, "error.no-permission"); return true; }
        String action = context.argument(0).toLowerCase(Locale.ROOT);
        if (action.isBlank() || action.equals("status")) {
            var state = repository.maintenance(); reply(sender, "Maintenance: " + (state.active() ? "ON" : "OFF") + ". " + state.reason()); return true;
        }
        if(action.equals("list")) {
            var state=repository.maintenance();reply(sender,"Allowed in-game names: "+String.join(", ",state.names().stream().sorted().limit(100).toList())
                    +". Stored UUID entries: "+state.allowed().size()+". Configuration entries: "+configuredAllows().names().size()+" names / "+configuredAllows().uuids().size()+" UUIDs.");return true;
        }
        if (action.equals("allow") || action.equals("remove")) {
            if (context.arguments().length != 2) { usage(sender); return true; }
            String value=context.argument(1);
            try {
                boolean uuid=value.matches("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
                respond(sender,uuid?repository.allow(UUID.fromString(value),action.equals("allow"),actor(sender))
                        :repository.allowName(value,action.equals("allow"),actor(sender)),
                        "Maintenance access for "+value+" saved and audited. Configuration allowlists remain separate.");
            } catch (IllegalArgumentException invalid) { reply(sender,"Use /maintenance "+action+" Alex with the player's exact in-game name. Names are case-insensitive."); }
            return true;
        }
        if (!action.equals("on") && !action.equals("off")) { usage(sender); return true; }
        if (action.equals("on") && sender instanceof Player player && !allowed(player.getUniqueId(),player.getName())) {
            reply(sender, "Allow yourself first: /maintenance allow " + player.getName() + ". This prevents locking yourself out."); return true;
        }
        String reason = context.arguments().length > 1 ? context.joinedFrom(1) : "Server maintenance";
        respond(sender, repository.maintenance(action.equals("on"), reason, actor(sender)),
                "Maintenance " + action.toUpperCase(Locale.ROOT) + " saved. Existing players are not automatically kicked.");
        return true;
    }
    private void usage(CommandSender sender) { reply(sender, "/maintenance status | list | on/off [reason] | allow/remove <IGN>"); }
    public List<String> maintenanceSuggestions(CommandContext context) {
        if(!context.sender().hasPermission("essentialsdx.command.maintenance"))return List.of();
        if(context.arguments().length<=1)return List.of("on","off","status","list","allow","remove");
        if(context.arguments().length==2&&context.argument(0).equalsIgnoreCase("remove"))return repository.maintenance().names().stream().sorted().toList();
        if(context.arguments().length==2&&context.argument(0).equalsIgnoreCase("allow"))return Bukkit.getOnlinePlayers().stream().map(Player::getName).sorted().toList();
        return List.of();
    }
    public boolean unbanIp(CommandContext context) {
        if (!enabled(IP_BANS, "unbanip") || !context.sender().hasPermission("essentialsdx.command.unbanip")) { messages.send(context.sender(), "error.no-permission"); return true; }
        if (context.arguments().length < 2) { reply(context.sender(), "/unbanip <ban-reference-UUID> <audit reason>"); return true; }
        try { respond(context.sender(), repository.revoke(UUID.fromString(context.argument(0)), context.joinedFrom(1), actor(context.sender())), "IP ban revoked; original case and audit remain stored."); }
        catch (IllegalArgumentException invalid) { reply(context.sender(), "Invalid ban UUID or audit reason."); }
        return true;
    }
    public boolean banIp(CommandContext context) {
        var sender = context.sender();
        if (!enabled(IP_BANS, "banip") || !sender.hasPermission("essentialsdx.command.banip")
                || !sender.hasPermission("essentialsdx.punish.action.ip_ban")) { messages.send(sender, "error.no-permission"); return true; }
        if (context.arguments().length < 3) { reply(sender, "/banip <online-player> <duration|permanent> <reason (at least 8 characters)>"); return true; }
        var target = Bukkit.getPlayerExact(context.argument(0));
        if (target == null) { reply(sender, "Target must be online. Raw IP input is deliberately unsupported."); return true; }
        Duration duration = context.argument(1).equalsIgnoreCase("permanent") ? Duration.ZERO : DurationParser.parse(context.argument(1)).orElse(null);
        String reason = context.joinedFrom(2);
        if (duration == null || duration.isNegative() || reason.strip().length() < 8 || reason.length() > 1000) { reply(sender, "Use a valid duration (such as 1d) and an explanatory reason of 8..1000 characters."); return true; }
        long revision = configs.revision(); String actor = actor(sender);
        scheduler.runEntity(target, () -> {
            var address = target.getAddress(); UUID id = target.getUniqueId();
            if (!target.isOnline() || address == null || address.getAddress() == null) { reply(sender, "Target disconnected; no IP ban applied."); return; }
            var policy = new PunishmentPolicy(configs.file(PunishmentPolicy.FILE));
            int targetPower = policy.role(target::hasPermission, target.isOp(), false).power();
            byte[] bytes = address.getAddress().getAddress();
            Runnable authorize = () -> {
                var staff = new PunishmentPolicy(configs.file(PunishmentPolicy.FILE)).role(sender::hasPermission, sender.isOp(), !(sender instanceof Player));
                if (configs.revision() != revision || !enabled(IP_BANS, "banip") || !sender.hasPermission("essentialsdx.command.banip")
                        || !sender.hasPermission("essentialsdx.punish.action.ip_ban") || staff.power() <= targetPower
                        || sender instanceof Player player && player.getUniqueId().equals(id)
                        || duration.isZero() && !staff.permanent()
                        || !staff.maximum().isZero() && duration.compareTo(staff.maximum()) > 0) {
                    reply(sender, "IP ban denied: permission, role duration, target rank or configuration changed."); return;
                }
                try {
                    repository.ban(id, bytes, duration.toMillis(), reason, actor).whenComplete((ban, failure) -> {
                        if (failure != null) { reply(sender, "IP ban was not confirmed; check the reason/reference and storage."); return; }
                        reply(sender, "IP ban committed. Reference: " + ban.id() + ". Shared-IP players are also affected.");
                        scheduler.runEntity(target, () -> {
                            var current = target.getAddress();
                            if (target.isOnline() && current != null && current.getAddress() != null
                                    && repository.banned(current.getAddress().getAddress(), System.currentTimeMillis()).isPresent())
                                target.kickPlayer(messages.legacy("<red>Connection blocked.</red><newline><gray>Reference: <reference></gray>", Map.of("reference", ban.id())));
                        }, () -> { });
                    });
                } catch (IllegalArgumentException invalid) { reply(sender, "IP ban duration exceeds 3650 days or reason is invalid."); }
            };
            if (sender instanceof Player player) scheduler.runEntity(player, authorize, () -> { }); else scheduler.runGlobal(authorize);
        }, () -> reply(sender, "Target retired before inspection; no IP ban applied."));
        return true;
    }
}
