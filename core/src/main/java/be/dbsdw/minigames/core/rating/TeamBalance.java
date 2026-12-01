package be.dbsdw.minigames.core.rating;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * Splits the players of a public match into two teams of {@code ceil(n/2)} (team 0) and {@code floor(n/2)}
 * players whose strengths are as close as possible. Strength is the average rating, plus
 * {@code extraPlayerBonus} for each player a team has more than the other. Every split is tried; ties
 * are broken at random.
 */
public final class TeamBalance {
    private static final int MAX_PLAYERS = 12;

    private TeamBalance() {}

    public static List<List<UUID>> split(List<UUID> players, Map<UUID, Double> ratings, double extraPlayerBonus,
                                         RandomGenerator rnd) {
        int n = players.size();
        if (n < 2 || n > MAX_PLAYERS) {
            throw new IllegalArgumentException("can balance 2 to " + MAX_PLAYERS + " players, got " + n);
        }
        double[] value = new double[n];
        for (int i = 0; i < n; i++) {
            value[i] = ratings.getOrDefault(players.get(i), Rating.START.value());
        }
        int big = (n + 1) / 2;
        int small = n / 2;
        double bonus = extraPlayerBonus * (big - small);
        List<Integer> best = new ArrayList<>();
        double bestDiff = Double.MAX_VALUE;
        for (int mask = 0; mask < (1 << n); mask++) {
            if (Integer.bitCount(mask) != big) {
                continue;
            }
            double sumBig = 0;
            double sumSmall = 0;
            for (int i = 0; i < n; i++) {
                if ((mask & (1 << i)) != 0) {
                    sumBig += value[i];
                } else {
                    sumSmall += value[i];
                }
            }
            double diff = Math.abs(sumBig / big + bonus - sumSmall / small);
            if (diff < bestDiff - 1e-9) {
                bestDiff = diff;
                best.clear();
                best.add(mask);
            } else if (Math.abs(diff - bestDiff) <= 1e-9) {
                best.add(mask);
            }
        }
        int mask = best.get(rnd.nextInt(best.size()));
        List<UUID> team0 = new ArrayList<>();
        List<UUID> team1 = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            ((mask & (1 << i)) != 0 ? team0 : team1).add(players.get(i));
        }
        return List.of(List.copyOf(team0), List.copyOf(team1));
    }
}
