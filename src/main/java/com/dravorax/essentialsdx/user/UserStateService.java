package com.dravorax.essentialsdx.user;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import java.util.Collections;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class UserStateService {
    private final ConcurrentHashMap<UUID, StoredLocation> previousLocations = new ConcurrentHashMap<>();
    private final java.util.Map<UUID, UUID> replyTargets = new java.util.HashMap<>();
    private final java.util.Map<UUID, Object> replySessions = new java.util.HashMap<>();
    private final ConcurrentHashMap<UUID, Set<UUID>> ignoredPlayers = new ConcurrentHashMap<>();
    private final Set<UUID> godMode = ConcurrentHashMap.newKeySet();
    private final Set<UUID> vanished = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<UUID, UUID> retiringVanish = new ConcurrentHashMap<>();
    private final Set<UUID> revealOnJoin = ConcurrentHashMap.newKeySet();
    private final Set<UUID> socialSpies = ConcurrentHashMap.newKeySet();
    private final Set<UUID> commandSpies = ConcurrentHashMap.newKeySet();
    private final Set<UUID> staffChat = ConcurrentHashMap.newKeySet();
    private final Set<UUID> automaticTpa = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<UUID, org.bukkit.GameMode> spectatorOrigins = new ConcurrentHashMap<>();

    public void beginSpectating(UUID player, org.bukkit.GameMode previous) { spectatorOrigins.putIfAbsent(player, previous); }
    public Optional<org.bukkit.GameMode> spectatorOrigin(UUID player) { return Optional.ofNullable(spectatorOrigins.get(player)); }
    public Optional<org.bukkit.GameMode> finishSpectating(UUID player) { return Optional.ofNullable(spectatorOrigins.remove(player)); }

    /** Session-only consent: disconnecting always disables automatic incoming TPA. */
    public boolean automaticTpa(UUID player) { return automaticTpa.contains(player); }
    public void automaticTpa(UUID player, boolean enabled) {
        if (enabled) automaticTpa.add(player); else automaticTpa.remove(player);
    }
    private final Set<UUID> afkPlayers = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<UUID, Long> lastActivity = new ConcurrentHashMap<>();

    public void previousLocation(final UUID player, final StoredLocation location) {
        previousLocations.put(player, location);
    }

    public Optional<StoredLocation> previousLocation(final UUID player) {
        return Optional.ofNullable(previousLocations.get(player));
    }

    public synchronized void beginSession(final UUID player) {
        replySessions.putIfAbsent(player, new Object());
    }

    public synchronized Optional<Conversation> captureConversation(final UUID sender, final UUID recipient) {
        final Object senderSession = replySessions.get(sender);
        final Object recipientSession = replySessions.get(recipient);
        if (senderSession == null || recipientSession == null) return Optional.empty();
        return Optional.of(new Conversation(sender, recipient, senderSession, recipientSession));
    }

    public synchronized boolean conversationCurrent(final Conversation conversation) {
        return replySessions.get(conversation.sender()) == conversation.senderSession()
                && replySessions.get(conversation.recipient()) == conversation.recipientSession();
    }

    public synchronized void rememberConversation(final Conversation conversation) {
        if (!conversationCurrent(conversation)) return;
        replyTargets.put(conversation.sender(), conversation.recipient());
        replyTargets.put(conversation.recipient(), conversation.sender());
    }

    public synchronized Optional<UUID> replyTarget(final UUID player) {
        return Optional.ofNullable(replyTargets.get(player));
    }

    public record Conversation(UUID sender, UUID recipient, Object senderSession, Object recipientSession) { }

    public boolean toggleIgnore(final UUID player, final UUID ignored) {
        final boolean[] nowIgnored = {false};
        ignoredPlayers.compute(player, (id, existing) -> {
            final Set<UUID> ignoredSet = existing == null ? ConcurrentHashMap.newKeySet() : existing;
            if (ignoredSet.remove(ignored)) return ignoredSet.isEmpty() ? null : ignoredSet;
            ignoredSet.add(ignored);
            nowIgnored[0] = true;
            return ignoredSet;
        });
        return nowIgnored[0];
    }

    public boolean ignores(final UUID player, final UUID candidate) {
        return ignoredPlayers.getOrDefault(player, Collections.emptySet()).contains(candidate);
    }

    public boolean toggleGod(final UUID player) {
        return toggle(godMode, player);
    }

    public boolean god(final UUID player) {
        return godMode.contains(player);
    }

    public boolean toggleVanish(final UUID player) {
        final boolean enabled = toggle(vanished, player);
        if (enabled) retiringVanish.remove(player);
        return enabled;
    }

    /** Called on the player's owner (or for an offline UUID); protection remains until viewers catch up. */
    public UUID retireVanish(final UUID player) {
        UUID token = retiringVanish.computeIfAbsent(player, ignored -> UUID.randomUUID()); vanished.remove(player); return token;
    }
    public void finishVanishRetirement(UUID player, UUID token) { retiringVanish.remove(player, token); }
    public boolean vanishProtected(UUID player) { return vanished.contains(player) || retiringVanish.containsKey(player); }
    public Set<UUID> retiringVanishPlayers() { return Set.copyOf(retiringVanish.keySet()); }
    public void revealOnNextJoin(UUID player) { revealOnJoin.add(player); }
    public boolean takeVanishReveal(UUID player) { return revealOnJoin.remove(player); }

    public boolean vanished(final UUID player) {
        return vanished.contains(player);
    }

    public Set<UUID> vanishedPlayers() {
        return Set.copyOf(vanished);
    }

    public boolean toggleSocialSpy(final UUID player) {
        return toggle(socialSpies, player);
    }

    public boolean socialSpy(final UUID player) {
        return socialSpies.contains(player);
    }

    public Set<UUID> socialSpies() {
        return Set.copyOf(socialSpies);
    }

    public boolean toggleCommandSpy(final UUID player) {
        return toggle(commandSpies, player);
    }

    public boolean commandSpy(final UUID player) {
        return commandSpies.contains(player);
    }

    public Set<UUID> commandSpies() {
        return Set.copyOf(commandSpies);
    }

    public boolean toggleStaffChat(final UUID player) {
        return toggle(staffChat, player);
    }

    public void staffChat(final UUID player, final boolean enabled) {
        if (enabled) {
            staffChat.add(player);
        } else {
            staffChat.remove(player);
        }
    }

    public boolean staffChat(final UUID player) {
        return staffChat.contains(player);
    }

    public boolean setAfk(final UUID player, final boolean afk) {
        return afk ? afkPlayers.add(player) : afkPlayers.remove(player);
    }

    public boolean afk(final UUID player) {
        return afkPlayers.contains(player);
    }

    /** Records activity and returns true when it cleared an existing AFK state. */
    public boolean activity(final UUID player, final long now) {
        final boolean[] cleared = {false};
        lastActivity.compute(player, (ignored, previous) -> {
            cleared[0] = afkPlayers.remove(player);
            return previous == null ? now : Math.max(now, previous);
        });
        return cleared[0];
    }

    /** Atomically rechecks activity when a delayed AFK sweep reaches the owning player. */
    public boolean markAfkIfIdle(final UUID player, final long now, final long timeoutMillis) {
        final boolean[] changed = {false};
        lastActivity.computeIfPresent(player, (ignored, activeAt) -> {
            if (now >= activeAt && now - activeAt >= Math.max(0L, timeoutMillis)) {
                changed[0] = afkPlayers.add(player);
            }
            return activeAt;
        });
        return changed[0];
    }

    public long lastActivity(final UUID player, final long fallback) {
        return lastActivity.getOrDefault(player, fallback);
    }

    public void removeEphemeral(final UUID player) {
        synchronized (this) {
            replySessions.remove(player);
            replyTargets.remove(player);
            replyTargets.entrySet().removeIf(entry -> entry.getValue().equals(player));
        }
        godMode.remove(player);
        socialSpies.remove(player);
        commandSpies.remove(player);
        staffChat.remove(player);
        automaticTpa.remove(player);
        spectatorOrigins.remove(player);
        lastActivity.compute(player, (ignored, activity) -> {
            afkPlayers.remove(player);
            return null;
        });
    }

    private static boolean toggle(final Set<UUID> set, final UUID value) {
        if (set.remove(value)) {
            return false;
        }
        set.add(value);
        return true;
    }
}
