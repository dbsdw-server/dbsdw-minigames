package be.dbsdw.minigames.progress;

import java.util.EnumMap;
import java.util.Map;

/**
 * Which rank a player's statistics earn: each rank above Beginner needs a play time (hours) and a number of done
 * advancements. Both read the server's own statistics, so a player who played long before quests existed is placed
 * at their real rank straight away.
 */
public final class RankRules {
    /** What a rank needs. */
    public record Need(long playHours, int advancements) {}

    static final long TICKS_PER_HOUR = 72_000;

    private final Map<Rank, Need> needs = new EnumMap<>(Rank.class);

    public RankRules(Map<Rank, Need> needs) {
        this.needs.putAll(needs);
        this.needs.put(Rank.BEGINNER, new Need(0, 0));
        for (Rank rank : Rank.values()) {
            this.needs.putIfAbsent(rank, new Need(Long.MAX_VALUE / TICKS_PER_HOUR, Integer.MAX_VALUE));
        }
    }

    public Need need(Rank rank) {
        return needs.get(rank);
    }

    public Rank rank(StatSource stats) {
        long hours = playHours(stats);
        int advancements = stats.advancementsDone();
        Rank earned = Rank.BEGINNER;
        for (Rank rank : Rank.values()) {
            Need need = needs.get(rank);
            if (hours >= need.playHours() && advancements >= need.advancements()) {
                earned = rank;
            } else {
                break; // ranks are climbed in order
            }
        }
        return earned;
    }

    /** Progress towards the next rank, 0..1: the mean of the play time and advancement fractions; 1 at the top. */
    public double towardsNext(StatSource stats) {
        Rank next = rank(stats).next();
        if (next == null) {
            return 1;
        }
        Need need = needs.get(next);
        double time = need.playHours() == 0 ? 1 : Math.min(1, (double) playHours(stats) / need.playHours());
        double adv = need.advancements() == 0 ? 1 : Math.min(1, (double) stats.advancementsDone() / need.advancements());
        return (time + adv) / 2;
    }

    public static long playHours(StatSource stats) {
        return stats.statistic("PLAY_ONE_MINUTE", null) / TICKS_PER_HOUR;
    }
}
