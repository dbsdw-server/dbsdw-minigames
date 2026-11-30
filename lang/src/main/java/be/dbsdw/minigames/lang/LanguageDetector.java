package be.dbsdw.minigames.lang;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Picks a player's language: a saved choice wins; otherwise Dutch when the Minecraft client language is
 * Dutch or the IP country is the Netherlands or Belgium; otherwise English.
 */
public final class LanguageDetector {
    private static final Set<String> DUTCH_COUNTRIES = Set.of("NL", "BE");

    private LanguageDetector() {
    }

    /**
     * @param saved        the explicit {@code /language} choice, if any
     * @param clientLocale the client's locale such as {@code nl_be} or {@code nl-BE}; null or empty when unknown
     * @param country      the ISO 3166 alpha-2 country of the IP address, if known
     */
    public static Lang detect(Optional<Lang> saved, String clientLocale, Optional<String> country) {
        if (saved.isPresent()) {
            return saved.get();
        }
        if ("nl".equals(languageOf(clientLocale))) {
            return Lang.NL;
        }
        if (country.map(c -> DUTCH_COUNTRIES.contains(c.toUpperCase(Locale.ROOT))).orElse(false)) {
            return Lang.NL;
        }
        return Lang.EN;
    }

    private static String languageOf(String locale) {
        if (locale == null) {
            return "";
        }
        String t = locale.strip().toLowerCase(Locale.ROOT);
        int cut = 0;
        while (cut < t.length() && t.charAt(cut) != '_' && t.charAt(cut) != '-') {
            cut++;
        }
        return t.substring(0, cut);
    }
}
