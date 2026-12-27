package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.messaging.MessageService;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public record CommandContext(CommandSender sender, String label, String[] arguments, MessageService messages) {
    public Optional<Player> player() {
        if (sender instanceof Player player) {
            return Optional.of(player);
        }
        messages.send(sender, "error.players-only");
        return Optional.empty();
    }

    public String argument(final int index) {
        return index >= 0 && index < arguments.length ? arguments[index] : "";
    }

    public String joinedFrom(final int index) {
        return index >= arguments.length ? "" : String.join(" ", Arrays.copyOfRange(arguments, index, arguments.length));
    }

    public String lowerArgument(final int index) {
        return argument(index).toLowerCase(Locale.ROOT);
    }
}

