package be.dbsdw.minigames.progress;

import java.util.List;

/**
 * Reads a player's progress: vanilla statistics and advancements (kept by the server, so they count back in time),
 * our own counters (things vanilla does not count, from the moment DbsdwProgress runs) and the live state of the player
 * (XP level, worn armour, enchantments carried). The one from {@link ProgressService#stats} reads the live player and
 * must be used on that player's thread (Folia).
 */
public interface StatSource {
    /** The statistic's raw value; {@code subject} is a material or entity type name, or null when untyped. */
    long statistic(String stat, String subject);

    boolean advancement(String key);

    /** How many advancements (not recipes) the player has done. */
    int advancementsDone();

    /** One of our own counters ({@link Counters}), 0 when never counted. */
    default long counter(String key) {
        return 0;
    }

    /** The player's XP level now. */
    default int level() {
        return 0;
    }

    /**
     * Worn armour pieces (head, chest, legs, feet) whose material is in {@code materials}; with an enchantment given,
     * only pieces that also carry it at {@code minLevel} or higher count.
     */
    default int wearing(List<String> materials, String enchantment, int minLevel) {
        return 0;
    }

    /** The highest level of {@code enchantment} on any item the player carries or wears (books count too). */
    default int enchantment(String enchantment) {
        return 0;
    }
}
