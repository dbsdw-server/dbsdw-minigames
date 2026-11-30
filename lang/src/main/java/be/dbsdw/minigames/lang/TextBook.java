package be.dbsdw.minigames.lang;

import java.io.Reader;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.yaml.snakeyaml.Yaml;

/**
 * The texts of both languages as flat {@code dotted.key} maps. Looking a key up in a language falls back to
 * English, then Dutch, then the key itself (reported once through {@code warn}), so a player never meets a
 * half-translated file as an error.
 */
public final class TextBook {
    private final Map<Lang, Map<String, String>> texts = new EnumMap<>(Lang.class);
    private final Consumer<String> warn;
    private final Set<String> warned = new HashSet<>();

    public TextBook(Map<Lang, Map<String, String>> texts, Consumer<String> warn) {
        for (Lang lang : Lang.values()) {
            this.texts.put(lang, Map.copyOf(texts.getOrDefault(lang, Map.of())));
        }
        this.warn = warn;
    }

    public String raw(Lang lang, String key) {
        String text = texts.get(lang).get(key);
        if (text == null) {
            text = texts.get(Lang.EN).get(key);
        }
        if (text == null) {
            text = texts.get(Lang.NL).get(key);
        }
        if (text == null) {
            synchronized (warned) {
                if (warned.add(key)) {
                    warn.accept(key);
                }
            }
            return key;
        }
        return text;
    }

    public Set<String> keys(Lang lang) {
        return texts.get(lang).keySet();
    }

    /** Reads a YAML text into {@code dotted.key -> text}. Unreadable or non-map YAML gives an empty map. */
    public static Map<String, String> flatten(Reader yaml) {
        Object root;
        try {
            root = new Yaml().load(yaml);
        } catch (RuntimeException e) {
            return Map.of();
        }
        Map<String, String> out = new HashMap<>();
        if (root instanceof Map<?, ?> map) {
            walk("", map, out);
        }
        return out;
    }

    private static void walk(String prefix, Map<?, ?> map, Map<String, String> out) {
        for (Map.Entry<?, ?> e : map.entrySet()) {
            String key = prefix + e.getKey();
            if (e.getValue() instanceof Map<?, ?> child) {
                walk(key + ".", child, out);
            } else if (e.getValue() != null) {
                out.put(key, String.valueOf(e.getValue()));
            }
        }
    }
}
