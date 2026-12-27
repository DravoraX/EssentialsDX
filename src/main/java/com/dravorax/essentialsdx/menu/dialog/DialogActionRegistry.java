package com.dravorax.essentialsdx.menu.dialog;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import org.bukkit.entity.Player;

/** One expiring, single-use registration per viewer, even when a dialog has a full item catalog. */
final class DialogActionRegistry {
    static final String NAMESPACE = "essentialsdx";
    private static final String PREFIX = "dialog/";
    private record Choice(String id, DialogRenderer.TextInput input) { }

    static final class Registration {
        private final String prefix = PREFIX + UUID.randomUUID() + "/";
        private final long expires = System.nanoTime() + DialogRenderer.ACTION_LIFETIME.toNanos();
        private final WeakReference<Player> viewer;
        private final List<Choice> choices;
        private final BiConsumer<String, String> callback;

        Registration(Player player, DialogRenderer.View view, BiConsumer<String, String> callback) {
            viewer = new WeakReference<>(player);
            var choices = new ArrayList<Choice>();
            for (var button : view.buttons()) choices.add(new Choice(button.id(), view.inputFor(button)));
            if (view.exit() != null) choices.add(new Choice(view.exit().id(), view.inputFor(view.exit())));
            this.choices = List.copyOf(choices);
            this.callback = callback;
        }

        String key(int index) { return prefix + index; }

        private Choice choice(String key) {
            if (!key.startsWith(prefix)) return null;
            int start = prefix.length();
            int length = key.length() - start;
            if (length < 1 || length > 4 || length > 1 && key.charAt(start) == '0') return null;
            int index = 0;
            for (int offset = start; offset < key.length(); offset++) {
                int digit = key.charAt(offset) - '0';
                if (digit < 0 || digit > 9) return null;
                index = index * 10 + digit;
            }
            return index < choices.size() ? choices.get(index) : null;
        }
    }

    private final ConcurrentHashMap<UUID, Registration> active = new ConcurrentHashMap<>();

    Registration register(Player player, DialogRenderer.View view, BiConsumer<String, String> action) {
        var registration = new Registration(player, view, action);
        active.put(player.getUniqueId(), registration);
        return registration;
    }

    void clicked(Player player, String namespace, String key, Supplier<String> readInput) {
        if (!NAMESPACE.equals(namespace) || !key.startsWith(PREFIX)) return;
        UUID owner = player.getUniqueId();
        var registration = active.get(owner);
        if (registration == null || registration.viewer.get() != player) return;
        if (System.nanoTime() - registration.expires >= 0) {
            active.remove(owner, registration);
            return;
        }
        var choice = registration.choice(key);
        if (choice == null) return;
        String input = null;
        if (choice.input() != null) {
            input = readInput.get();
            if (!DialogRenderer.validText(input, choice.input().maxLength())) return;
        }
        if (active.remove(owner, registration)) registration.callback.accept(choice.id(), input);
    }

    void remove(Player player, Registration registration) { active.remove(player.getUniqueId(), registration); }
    void remove(Player player) { active.remove(player.getUniqueId()); }
    void clear() { active.clear(); }
}
