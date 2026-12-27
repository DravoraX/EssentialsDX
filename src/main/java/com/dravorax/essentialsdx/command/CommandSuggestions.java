package com.dravorax.essentialsdx.command;

import java.util.List;

@FunctionalInterface
public interface CommandSuggestions {
    List<String> suggest(CommandContext context);
}

