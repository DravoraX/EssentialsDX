package com.dravorax.essentialsdx.util;

import java.util.regex.Pattern;

public final class NamePolicy {
    private static final Pattern DESTINATION_NAME = Pattern.compile("[A-Za-z0-9_-]{1,24}");

    private NamePolicy() { }

    public static boolean validDestinationName(final String name) {
        return name != null && DESTINATION_NAME.matcher(name).matches();
    }
}

