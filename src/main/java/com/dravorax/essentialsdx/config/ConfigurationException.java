package com.dravorax.essentialsdx.config;

import java.util.List;

/** A rejected candidate never replaces the last working configuration. */
public final class ConfigurationException extends IllegalStateException {
    private static final long serialVersionUID = 1L;
    private final java.util.ArrayList<String> problems;

    public ConfigurationException(final List<String> problems) {
        super(String.join("; ", problems));
        this.problems = new java.util.ArrayList<>(problems);
    }

    public List<String> problems() { return List.copyOf(problems); }
}
