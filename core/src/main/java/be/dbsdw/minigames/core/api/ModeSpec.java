package be.dbsdw.minigames.core.api;

import be.dbsdw.minigames.lang.Lang;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * One mode of a game, e.g. paintball team deathmatch.
 *
 * @param names MiniMessage text shown in menus, in each language
 */
public record ModeSpec(String gameId, String id, Names names, int teams, int minPerTeam, int maxPerTeam,
                       Set<ArenaFeature> features) {
    /** A mode name in both languages. */
    public record Names(String en, String nl) {
        public String get(Lang lang) {
            return lang == Lang.NL ? nl : en;
        }

        /** The mode name {@code key} of a plugin's message files, in both languages. */
        public static Names of(be.dbsdw.minigames.lang.LangMessages messages, String key) {
            return new Names(messages.raw(Lang.EN, key), messages.raw(Lang.NL, key));
        }
    }


    private static final Pattern ID = Pattern.compile("[a-z0-9_-]+");

    public ModeSpec {
        if (!ID.matcher(gameId).matches() || !ID.matcher(id).matches()) {
            throw new IllegalArgumentException("game and mode ids must match [a-z0-9_-]+: " + gameId + ":" + id);
        }
        if (teams < 2) {
            throw new IllegalArgumentException("a mode needs at least 2 teams");
        }
        if (minPerTeam < 1 || minPerTeam > maxPerTeam) {
            throw new IllegalArgumentException("need 1 <= minPerTeam <= maxPerTeam");
        }
        features = Set.copyOf(features);
    }

    /** A mode with the same name in every language (tests, and names that are the same in both). */
    public ModeSpec(String gameId, String id, String displayName, int teams, int minPerTeam, int maxPerTeam,
                    Set<ArenaFeature> features) {
        this(gameId, id, new Names(displayName, displayName), teams, minPerTeam, maxPerTeam, features);
    }

    /** MiniMessage text of the mode's name in a language. */
    public String displayName(Lang lang) {
        return names.get(lang);
    }

    /** The English name, for text that has no viewer (logs). */
    public String displayName() {
        return names.en();
    }

    public String key() {
        return gameId + ":" + id;
    }

    public int startMinimum() {
        return teams * minPerTeam;
    }

    public int maximum() {
        return teams * maxPerTeam;
    }
}
