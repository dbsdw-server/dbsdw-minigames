package be.dbsdw.minigames.tips;

import java.util.Locale;

/** Whether a typed command is one a tip waits for. */
final class CommandMatch {
    private CommandMatch() {}

    /**
     * True when {@code typed} ("/essentials:tpa Bob") starts with every word of {@code pattern} ("tpa", or
     * "team create"). Case and a {@code plugin:} prefix on the command are ignored.
     */
    static boolean matches(String typed, String pattern) {
        String[] words = words(typed);
        String[] want = pattern.strip().toLowerCase(Locale.ROOT).split("\\s+");
        if (words.length < want.length || want[0].isEmpty()) {
            return false;
        }
        for (int i = 0; i < want.length; i++) {
            if (!words[i].equals(want[i])) {
                return false;
            }
        }
        return true;
    }

    /** The command name without slash or namespace, lower case ("" for none). */
    static String label(String typed) {
        return words(typed)[0];
    }

    private static String[] words(String typed) {
        String text = typed.strip();
        while (text.startsWith("/")) {
            text = text.substring(1);
        }
        String[] words = text.toLowerCase(Locale.ROOT).split("\\s+");
        int colon = words[0].indexOf(':');
        if (colon >= 0) {
            words[0] = words[0].substring(colon + 1);
        }
        return words;
    }
}
