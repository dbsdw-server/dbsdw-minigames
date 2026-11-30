package be.dbsdw.minigames.lang;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Compares the English and Dutch file of one plugin: same keys and the same {@code <placeholder>} tags in every text. */
public final class MessageParity {
    private static final Pattern TAG = Pattern.compile("<([a-zA-Z_#][a-zA-Z0-9_#-]*)(:[^>]*)?>");
    private static final Set<String> STYLE = Set.of("bold", "b", "italic", "i", "em", "underlined", "u", "strikethrough", "st",
            "obfuscated", "obf", "reset", "newline", "br", "rainbow", "pre");
    private static final Set<String> COLOURS = Set.of("black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple",
            "gold", "gray", "grey", "dark_gray", "dark_grey", "blue", "green", "aqua", "red", "light_purple", "yellow", "white");
    private static final Set<String> WITH_ARGS = Set.of("font", "color", "colour", "c", "click", "hover", "gradient", "transition",
            "insert", "keybind", "key", "lang", "translatable", "tr", "selector", "score", "nbt");

    private MessageParity() {
    }

    /** One human-readable line per difference; empty when the two files match. {@code version} is not compared. */
    public static List<String> problems(Map<String, String> en, Map<String, String> nl) {
        return problems(en, nl, Set.of());
    }

    /**
     * Like {@link #problems(Map, Map)}, but the keys in {@code looseTags} may use different tag names in the two
     * languages: command usage hints such as {@code /stats <player>} versus {@code /stats <speler>}, which are text, not placeholders.
     */
    public static List<String> problems(Map<String, String> en, Map<String, String> nl, Set<String> looseTags) {
        List<String> out = new ArrayList<>();
        Set<String> keys = new TreeSet<>();
        keys.addAll(en.keySet());
        keys.addAll(nl.keySet());
        keys.remove("version");
        for (String key : keys) {
            String e = en.get(key);
            String n = nl.get(key);
            if (e == null) {
                out.add(key + ": missing in en");
            } else if (n == null) {
                out.add(key + ": missing in nl");
            } else {
                List<String> pe = placeholders(e);
                List<String> pn = placeholders(n);
                if (!pe.equals(pn) && !(looseTags.contains(key) && pe.size() == pn.size())) {
                    out.add(key + ": placeholders differ, en " + pe + " vs nl " + pn);
                }
            }
        }
        return out;
    }

    /** The placeholder tag names of a MiniMessage text, sorted, repeated names kept. Colours, styles and tags with arguments are skipped. */
    public static List<String> placeholders(String text) {
        List<String> names = new ArrayList<>();
        Matcher m = TAG.matcher(text);
        while (m.find()) {
            String name = m.group(1).toLowerCase(java.util.Locale.ROOT);
            boolean hasArgs = m.group(2) != null;
            if (name.startsWith("#") || STYLE.contains(name) || COLOURS.contains(name) || (hasArgs && WITH_ARGS.contains(name))) {
                continue;
            }
            names.add(name);
        }
        names.sort(null);
        return names;
    }
}
