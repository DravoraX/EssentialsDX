package com.dravorax.essentialsdx.discord;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small bounded JSON writer: player text is data, never a format or mention directive. */
final class DiscordText {
    private static final Pattern TOKENS = Pattern.compile("\\{(server|player|message)\\}");
    private DiscordText() { }

    static String format(final String format, final String server, final String player, final String message) {
        final Map<String, String> values = Map.of("server", safe(server), "player", safe(player), "message", safe(message));
        final Matcher matcher = TOKENS.matcher(format);
        final StringBuilder result = new StringBuilder();
        while (matcher.find()) matcher.appendReplacement(result, Matcher.quoteReplacement(values.get(matcher.group(1))));
        matcher.appendTail(result);
        return truncate(result.toString(), 2000);
    }

    static String safe(final String value) {
        final StringBuilder safe = new StringBuilder();
        final String bounded = truncate(value == null ? "" : value, 1024);
        for (int index = 0; index < bounded.length(); index++) {
            final char character = bounded.charAt(index);
            if (character == '§' && index + 1 < bounded.length()) { index++; continue; }
            if (Character.isISOControl(character)) { safe.append(' '); continue; }
            if (Character.isHighSurrogate(character)) {
                if (index + 1 < bounded.length() && Character.isLowSurrogate(bounded.charAt(index + 1)))
                    safe.append(character).append(bounded.charAt(++index));
                continue;
            }
            if (Character.isLowSurrogate(character)) continue;
            if ("\\`*_{}[]()<>#|~".indexOf(character) >= 0) safe.append('\\');
            safe.append(character);
            if (character == '@') safe.append('\u200b');
        }
        return safe.toString();
    }

    static String payload(final String content) {
        final StringBuilder json = new StringBuilder("{\"content\":\"");
        final String bounded = truncate(content, 2000);
        for (int index = 0; index < bounded.length(); index++) {
            final char character = bounded.charAt(index);
            switch (character) {
                case '"' -> json.append("\\\"");
                case '\\' -> json.append("\\\\");
                case '\n' -> json.append("\\n");
                case '\r' -> json.append("\\r");
                case '\t' -> json.append("\\t");
                default -> {
                    if (character < 0x20 || (Character.isSurrogate(character)
                            && !(Character.isHighSurrogate(character) && index + 1 < bounded.length()
                            && Character.isLowSurrogate(bounded.charAt(index + 1))))) json.append(' ');
                    else if (Character.isHighSurrogate(character)) json.append(character).append(bounded.charAt(++index));
                    else json.append(character);
                }
            }
        }
        return json.append("\",\"allowed_mentions\":{\"parse\":[],\"users\":[],\"roles\":[],\"replied_user\":false},\"flags\":4}").toString();
    }

    static String truncate(final String text, final int length) {
        if (text.length() <= length) return text;
        final int end = Character.isHighSurrogate(text.charAt(length - 1)) ? length - 1 : length;
        return text.substring(0, end);
    }
}
