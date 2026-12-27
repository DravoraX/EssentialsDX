package com.dravorax.essentialsdx.signs;

import com.dravorax.essentialsdx.util.NamePolicy;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** A deliberately closed action set: signs never contain executable command text. */
public record SignAction(Type type, String target) {
    private static final Set<String> KIT_CONTROL_WORDS = Set.of("claim", "edit", "save", "create", "delete",
            "reload", "list", "help", "upgrade", "preview", "recover", "inspect", "confirm");

    public enum Type {
        KIT("kit", true), WARP("warp", true), SPAWN("spawn", false),
        WORKBENCH("workbench", false), BALANCE("balance", false);

        private final String command;
        private final boolean requiresTarget;

        Type(final String command, final boolean requiresTarget) {
            this.command = command;
            this.requiresTarget = requiresTarget;
        }

        public String id() { return name().toLowerCase(Locale.ROOT); }
        public String command() { return command; }
        public String commandPermission() { return "essentialsdx.command." + command; }
    }

    public SignAction {
        if (type == null || target == null
                || (type.requiresTarget && !NamePolicy.validDestinationName(target))
                || (!type.requiresTarget && !target.isEmpty())
                || (type == Type.KIT && KIT_CONTROL_WORDS.contains(target.toLowerCase(Locale.ROOT)))) {
            throw new IllegalArgumentException("Invalid sign action");
        }
        target = target.toLowerCase(Locale.ROOT);
    }

    public static Optional<SignAction> fromInput(final String type, final String target) {
        if (type == null || target == null) return Optional.empty();
        try {
            return Optional.of(new SignAction(Type.valueOf(type.trim().toUpperCase(Locale.ROOT)), target.trim()));
        } catch (final IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }

    public static Optional<SignAction> fromMarker(final String marker) {
        if (marker == null || marker.length() > 64) return Optional.empty();
        final String[] parts = marker.split("\\|", -1);
        return parts.length == 3 && parts[0].equals("1") ? fromInput(parts[1], parts[2]) : Optional.empty();
    }

    public String marker() { return "1|" + type.id() + '|' + target; }
    public String[] arguments() { return target.isEmpty() ? new String[0] : new String[] {target}; }
    public String permission(final String operation) { return "essentialsdx.signs." + operation + '.' + type.id(); }
}
