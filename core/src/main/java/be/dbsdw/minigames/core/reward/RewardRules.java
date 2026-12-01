package be.dbsdw.minigames.core.reward;

import be.dbsdw.minigames.core.progress.XpRules;
import java.util.Collection;
import java.util.stream.Collectors;

/**
 * Survival money for one player after a public match.
 *
 * @param perPlayer            the winner's money per player in the match (a 3v3 pays 6 x this)
 * @param lossShare            the loser's share of the winner's money
 * @param drawShare            everyone's share of the winner's money on a draw
 * @param dailyCap             most money one player earns per day
 * @param repeatWindowMinutes  how far back matches against the same opponents count
 */
public record RewardRules(int perPlayer, double lossShare, double drawShare, long dailyCap, int repeatWindowMinutes) {
    public RewardRules {
        if (perPlayer < 0 || dailyCap < 0 || repeatWindowMinutes < 0) {
            throw new IllegalArgumentException("reward values must be >= 0");
        }
        if (lossShare < 0 || lossShare > 1 || drawShare < 0 || drawShare > 1) {
            throw new IllegalArgumentException("shares must be between 0 and 1");
        }
    }

    public static RewardRules defaults() {
        return new RewardRules(25, 1.0 / 3, 0.5, 3000, 60);
    }

    /** The money before the repeat and daily limits. */
    public long base(XpRules.Result result, int playersInMatch) {
        long win = (long) perPlayer * playersInMatch;
        return switch (result) {
            case WIN -> win;
            case LOSS -> Math.round(win * lossShare);
            case DRAW -> Math.round(win * drawShare);
        };
    }

    /**
     * The money to pay: full for the first two matches against the same opponents in the window
     * ({@code earlierSameOpponents} 0 or 1), half for the third, nothing after that; then at most what is
     * left of the daily cap.
     */
    public long amount(XpRules.Result result, int playersInMatch, int earlierSameOpponents, long earnedToday) {
        long money = base(result, playersInMatch);
        if (earlierSameOpponents == 2) {
            money = Math.round(money / 2.0);
        } else if (earlierSameOpponents > 2) {
            money = 0;
        }
        return Math.min(money, Math.max(0, dailyCap - earnedToday));
    }

    /** The same text for the same set of opponents, whatever their order. */
    public static String opponentsKey(Collection<java.util.UUID> opponents) {
        return opponents.stream().map(java.util.UUID::toString).sorted().collect(Collectors.joining(","));
    }
}
