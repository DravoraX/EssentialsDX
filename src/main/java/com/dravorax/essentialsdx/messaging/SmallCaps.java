package com.dravorax.essentialsdx.messaging;

/** Linear-time typography conversion for authored templates, never player-supplied values. */
public final class SmallCaps {
    private static final String LETTERS = "abcdefghijklmnopqrstuvwxyz";
    private static final String GLYPHS = "ᴀʙᴄᴅᴇғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ";

    private SmallCaps() { }

    public static String text(final String input) {
        final StringBuilder result = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            final char character = input.charAt(i);
            final int index = LETTERS.indexOf(Character.toLowerCase(character));
            result.append(index < 0 ? character : GLYPHS.charAt(index));
        }
        return result.toString();
    }

    public static String template(final String input) {
        final StringBuilder result = new StringBuilder(input.length());
        int position = 0;
        while (position < input.length()) {
            if (input.charAt(position) == '<' && (position == 0 || input.charAt(position - 1) != '\\')) {
                final int end = tagEnd(input, position + 1);
                if (end >= 0) {
                    result.append(input, position, end + 1);
                    position = end + 1;
                    continue;
                }
                result.append(prose(input.substring(position)));
                break;
            }
            int end = position + 1;
            while (end < input.length() && (input.charAt(end) != '<' || input.charAt(end - 1) == '\\')) {
                end++;
            }
            result.append(prose(input.substring(position, end)));
            position = end;
        }
        return result.toString();
    }

    private static String prose(final String input) {
        final StringBuilder result = new StringBuilder(input.length());
        int start = 0;
        while (start < input.length()) {
            if (Character.isWhitespace(input.charAt(start))) {
                result.append(input.charAt(start++));
                continue;
            }
            int end = start;
            while (end < input.length() && !Character.isWhitespace(input.charAt(end))) {
                end++;
            }
            final String token = input.substring(start, end);
            if (token.startsWith("/")) {
                // Keep the rest of a command example, including its literal arguments, copyable.
                int lineEnd = input.indexOf('\n', end);
                if (lineEnd < 0) { lineEnd = input.length(); }
                result.append(input, start, lineEnd);
                start = lineEnd;
                continue;
            }
            final boolean literal = token.indexOf('/') >= 0 || token.indexOf('\\') >= 0
                    || token.indexOf('@') >= 0 || token.contains(".yml") || token.contains(".json")
                    || token.contains(".toml") || token.contains(".jar") || token.contains(".com")
                    || token.contains(".net") || token.startsWith("#")
                    || token.startsWith("essentialsdx.");
            result.append(literal ? token : text(token));
            start = end;
        }
        return result.toString();
    }

    private static int tagEnd(final String input, final int start) {
        char quote = 0;
        boolean escaped = false;
        for (int i = start; i < input.length(); i++) {
            final char current = input.charAt(i);
            if (escaped) { escaped = false; continue; }
            if (current == '\\') { escaped = true; continue; }
            if (quote != 0) {
                if (current == quote) { quote = 0; }
            } else if (current == '\'' || current == '"') {
                quote = current;
            } else if (current == '>') {
                return i;
            }
        }
        return -1;
    }
}
