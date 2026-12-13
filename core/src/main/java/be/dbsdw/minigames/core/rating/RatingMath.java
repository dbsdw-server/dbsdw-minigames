package be.dbsdw.minigames.core.rating;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

/**
 * Elo-style rating update for a two-team match: a team's strength is its average rating, every player
 * on a team moves by {@code K x (score - expected)}, with K 64 for a player's first 10 matches and 32
 * after that.
 */
public final class RatingMath {
    static final int NEW_PLAYER_MATCHES = 10;
    static final double K_NEW = 64;
    static final double K = 32;

    private RatingMath() {}

    /** The ratings after the match, in the same shape; {@code winner} empty is a draw. */
    public static List<List<Rating>> update(List<List<Rating>> teams, OptionalInt winner) {
        if (teams.size() != 2 || teams.get(0).isEmpty() || teams.get(1).isEmpty()) {
            throw new IllegalArgumentException("need exactly two teams with players");
        }
        double a = average(teams.get(0));
        double b = average(teams.get(1));
        double expectedA = 1 / (1 + Math.pow(10, (b - a) / 400));
        double[] expected = {expectedA, 1 - expectedA};
        List<List<Rating>> out = new ArrayList<>();
        for (int t = 0; t < 2; t++) {
            double score = winner.isEmpty() ? 0.5 : winner.getAsInt() == t ? 1 : 0;
            List<Rating> team = new ArrayList<>();
            for (Rating r : teams.get(t)) {
                double k = r.matches() < NEW_PLAYER_MATCHES ? K_NEW : K;
                team.add(new Rating(r.value() + k * (score - expected[t]), r.matches() + 1));
            }
            out.add(List.copyOf(team));
        }
        return List.copyOf(out);
    }

    private static double average(List<Rating> team) {
        return team.stream().mapToDouble(Rating::value).average().orElseThrow();
    }
}
