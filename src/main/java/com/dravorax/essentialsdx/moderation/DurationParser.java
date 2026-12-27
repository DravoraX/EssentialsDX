package com.dravorax.essentialsdx.moderation;

import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DurationParser {
    private static final Pattern PART = Pattern.compile("(\\d+)(mo|[smhdwy])", Pattern.CASE_INSENSITIVE);
    private static final long MAX_MILLIS = Duration.ofDays(3650).toMillis();

    private DurationParser() { }

    public static Optional<Duration> parse(final String input) {
        if (input == null || input.isBlank() || input.equalsIgnoreCase("permanent")
                || input.equalsIgnoreCase("perm")) {
            return Optional.of(Duration.ZERO);
        }
        final String normalized = input.toLowerCase(Locale.ROOT).replace(" ", "");
        final Matcher matcher = PART.matcher(normalized);
        long total = 0L;
        int consumed = 0;
        while (matcher.find()) {
            if (matcher.start() != consumed) {
                return Optional.empty();
            }
            final long value;
            try {
                value = Long.parseLong(matcher.group(1));
            } catch (final NumberFormatException exception) {
                return Optional.empty();
            }
            final long unit = switch (matcher.group(2).toLowerCase(Locale.ROOT)) {
                case "s" -> 1_000L;
                case "m" -> 60_000L;
                case "h" -> 3_600_000L;
                case "d" -> 86_400_000L;
                case "w" -> 604_800_000L;
                case "mo" -> 2_592_000_000L;
                case "y" -> 31_536_000_000L;
                default -> 0L;
            };
            try {
                total = Math.addExact(total, Math.multiplyExact(value, unit));
            } catch (final ArithmeticException exception) {
                return Optional.empty();
            }
            if (total <= 0L || total > MAX_MILLIS) {
                return Optional.empty();
            }
            consumed = matcher.end();
        }
        return consumed == normalized.length() && total > 0L
                ? Optional.of(Duration.ofMillis(total)) : Optional.empty();
    }

    public static String describe(final long durationMillis) {
        if (durationMillis == 0L) {
            return "Permanent";
        }
        long seconds = Math.max(1L, durationMillis / 1000L);
        final long days = seconds / 86_400L;
        seconds %= 86_400L;
        final long hours = seconds / 3_600L;
        seconds %= 3_600L;
        final long minutes = seconds / 60L;
        seconds %= 60L;
        final StringBuilder value = new StringBuilder();
        if (days > 0) {
            value.append(days).append('d').append(' ');
        }
        if (hours > 0) {
            value.append(hours).append('h').append(' ');
        }
        if (minutes > 0) {
            value.append(minutes).append('m').append(' ');
        }
        if (seconds > 0) value.append(seconds).append('s');
        return value.toString().trim();
    }
}
