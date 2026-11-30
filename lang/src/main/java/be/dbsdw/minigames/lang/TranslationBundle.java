package be.dbsdw.minigames.lang;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.minimessage.translation.MiniMessageTranslationStore;

/**
 * Registers every text of a {@link TextBook} as an Adventure translation, so that Paper renders
 * {@code Component.translatable(prefix + key)} in the language of the recipient. Each language gets every key,
 * with the English then Dutch fallback already applied; any other client language gets English.
 */
public final class TranslationBundle {
    static final Locale ENGLISH = Locale.ENGLISH;
    static final Locale DUTCH = Locale.forLanguageTag("nl");

    private TranslationBundle() {
    }

    public static MiniMessageTranslationStore build(Key name, String prefix, TextBook book) {
        MiniMessageTranslationStore store = MiniMessageTranslationStore.create(name);
        store.defaultLocale(ENGLISH);
        Set<String> keys = new HashSet<>();
        keys(book).forEach(key -> keys.add(prefix + key));
        store.registerAll(ENGLISH, keys, key -> book.raw(Lang.EN, key.substring(prefix.length())));
        store.registerAll(DUTCH, keys, key -> book.raw(Lang.NL, key.substring(prefix.length())));
        return store;
    }

    /** All keys of either language, without the {@code version} entry. */
    public static Set<String> keys(TextBook book) {
        Set<String> keys = new HashSet<>(book.keys(Lang.EN));
        keys.addAll(book.keys(Lang.NL));
        keys.remove("version");
        return keys;
    }
}
