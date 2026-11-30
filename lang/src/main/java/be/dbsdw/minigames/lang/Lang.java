package be.dbsdw.minigames.lang;

import java.util.Locale;
import java.util.Optional;

/** The two languages the servers speak. English is the primary one. */
public enum Lang {
    EN("en"),
    NL("nl");

    private final String code;

    Lang(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    /** {@code en} or {@code nl} in any case, surrounding spaces ignored; anything else is empty. */
    public static Optional<Lang> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String t = text.strip().toLowerCase(Locale.ROOT);
        for (Lang lang : values()) {
            if (lang.code.equals(t)) {
                return Optional.of(lang);
            }
        }
        return Optional.empty();
    }
}
