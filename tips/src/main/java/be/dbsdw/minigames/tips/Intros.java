package be.dbsdw.minigames.tips;

import java.util.List;

/**
 * The first-time explanations: Welcome (first login), Quests (first /quests) and Collections (first /collections).
 * Each page has a picture card from the survival pack ({@code intro.<id>.<page>.title|text} in the messages).
 */
final class Intros {
    /**
     * @param id        the name used by {@code Guide.gate} and the message keys
     * @param version   raise to show the explanation to everyone once more
     * @param pages     how many pages
     * @param firstCard the card of page 0; page n uses card {@code firstCard + n}
     */
    record Intro(String id, int version, int pages, int firstCard) {}

    static final Intro WELCOME = new Intro("welcome", 1, 3, 0);
    static final Intro QUESTS = new Intro("quests", 1, 3, 3);
    static final Intro COLLECTIONS = new Intro("collections", 1, 2, 6);
    static final List<Intro> ALL = List.of(WELCOME, QUESTS, COLLECTIONS);
    /** The card of the /tutorial menu. */
    static final int MENU_CARD = 8;

    private Intros() {}

    static Intro get(String id) {
        for (Intro intro : ALL) {
            if (intro.id().equals(id)) {
                return intro;
            }
        }
        return null;
    }
}
