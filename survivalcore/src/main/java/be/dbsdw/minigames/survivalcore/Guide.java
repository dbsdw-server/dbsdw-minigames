package be.dbsdw.minigames.survivalcore;

import org.bukkit.entity.Player;

/**
 * The hook between the survival plugins and DbsdwTips (first-time explanations and tips). Quests, collections and
 * progress call it; DbsdwTips installs the handler. Without DbsdwTips {@link #gate} simply opens and
 * {@link #milestone} does nothing, so the plugins never depend on it.
 */
public final class Guide {
    /** What DbsdwTips does with the calls. Called on the player's thread. */
    public interface Handler {
        /** Shows the first-time explanation {@code intro} when the player has not seen it, then runs {@code open}. */
        void gate(Player player, String intro, Runnable open);

        /** The player reached {@code key} (e.g. {@code quests.claim}); tips may react. */
        void milestone(Player player, String key);
    }

    /** A story or daily/weekly quest was claimed. */
    public static final String QUEST_CLAIM = "quests.claim";
    /** A quest was pinned to the tracker. */
    public static final String QUEST_TRACK = "quests.track";
    /** The daily or weekly quests were opened. */
    public static final String QUEST_PERIODIC = "quests.periodic";
    /** The player reached a higher rank. */
    public static final String RANK_UP = "rank.up";

    private static volatile Handler handler;

    private Guide() {}

    public static void install(Handler h) {
        handler = h;
    }

    /** Removes {@code h} if it is still the installed handler. */
    public static void uninstall(Handler h) {
        if (handler == h) {
            handler = null;
        }
    }

    /** Opens via the handler (which may show an explanation first), or runs {@code open} at once without one. */
    public static void gate(Player player, String intro, Runnable open) {
        Handler h = handler;
        if (h == null) {
            open.run();
            return;
        }
        try {
            h.gate(player, intro, open);
        } catch (RuntimeException e) {
            open.run();
            throw e;
        }
    }

    public static void milestone(Player player, String key) {
        Handler h = handler;
        if (h != null) {
            h.milestone(player, key);
        }
    }
}
