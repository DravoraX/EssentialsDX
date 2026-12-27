package com.dravorax.essentialsdx.command;

@FunctionalInterface
public interface CommandAction {
    boolean execute(CommandContext context);
}

