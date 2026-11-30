package be.dbsdw.minigames.quests;

import be.dbsdw.minigames.lang.Lang;

/** A quest text in English and Dutch (MiniMessage); Dutch falls back to English when it is missing. */
record Text(String en, String nl) {
    static final Text EMPTY = new Text("", "");

    String get(Lang lang) {
        return lang == Lang.NL && nl != null && !nl.isBlank() ? nl : en;
    }

    boolean isEmpty() {
        return en == null || en.isBlank();
    }
}
