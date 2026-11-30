package be.dbsdw.minigames.progress;

/**
 * Reads a player's vanilla statistics and advancements. The one from {@link ProgressService#stats} reads the live
 * player and must be used on that player's thread (Folia).
 */
public interface StatSource {
    /** The statistic's raw value; {@code subject} is a material or entity type name, or null when untyped. */
    long statistic(String stat, String subject);

    boolean advancement(String key);

    /** How many advancements (not recipes) the player has done. */
    int advancementsDone();
}
