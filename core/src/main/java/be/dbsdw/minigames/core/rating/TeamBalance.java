package be.dbsdw.minigames.core.rating;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;
import java.util.stream.IntStream;

/**
 * Splits the players of a match into two teams of {@code ceil(n/2)} (team 0) and {@code floor(n/2)}
 * players whose strengths are as close as possible. Strength is the average rating, plus
 * {@code extraPlayerBonus} for each player a team has more than the other. Up to 12 players every split is
 * tried and ties are broken at random. More players make that too many splits: they are dealt out in a
 * snake draft on rating, then pairs are swapped across the teams while a swap makes the difference smaller.
 */
public final class TeamBalance {
    /** Most players for the exact search ({@code C(12,6)} = 924 splits). */
    private static final int EXACT_MAX = 12;
    /** A swap must win at least this much, so rounding can never make the swaps go in circles. */
    private static final double MIN_GAIN = 1e-9;

    private TeamBalance() {}

    public static List<List<UUID>> split(List<UUID> players, Map<UUID, Double> ratings, double extraPlayerBonus,
                                         RandomGenerator rnd) {
        int n = players.size();
        if (n < 2) {
            throw new IllegalArgumentException("can balance 2 or more players, got " + n);
        }
        double[] value = new double[n];
        for (int i = 0; i < n; i++) {
            value[i] = ratings.getOrDefault(players.get(i), Rating.START.value());
        }
        return n <= EXACT_MAX ? exact(players, value, extraPlayerBonus, rnd)
                : draftAndSwap(players, value, extraPlayerBonus, rnd);
    }

    private static List<List<UUID>> exact(List<UUID> players, double[] value, double extraPlayerBonus,
                                          RandomGenerator rnd) {
        int n = players.size();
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

    /** Snake draft on rating, then the best swap across the teams again and again until none helps. */
    private static List<List<UUID>> draftAndSwap(List<UUID> players, double[] value, double extraPlayerBonus,
                                                 RandomGenerator rnd) {
        int n = players.size();
        List<Integer> order = new ArrayList<>(IntStream.range(0, n).boxed().toList());
        Collections.shuffle(order, rnd);
        order.sort(Comparator.comparingDouble((Integer i) -> value[i]).reversed());
        List<Integer> first = new ArrayList<>();
        List<Integer> second = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            (i % 4 == 0 || i % 4 == 3 ? first : second).add(order.get(i));
        }
        // Team 0 is the bigger one; with equal sizes the draft's first team is team 0 or not by chance.
        boolean swapNames = first.size() < second.size() || first.size() == second.size() && rnd.nextBoolean();
        List<Integer> team0 = swapNames ? second : first;
        List<Integer> team1 = swapNames ? first : second;
        double bonus = extraPlayerBonus * (team0.size() - team1.size());
        double sum0 = team0.stream().mapToDouble(i -> value[i]).sum();
        double sum1 = team1.stream().mapToDouble(i -> value[i]).sum();
        double diff = Math.abs(sum0 / team0.size() + bonus - sum1 / team1.size());
        while (true) {
            int bestA = -1;
            int bestB = -1;
            double bestDiff = diff - MIN_GAIN;
            for (int a = 0; a < team0.size(); a++) {
                for (int b = 0; b < team1.size(); b++) {
                    double change = value[team1.get(b)] - value[team0.get(a)];
                    double d = Math.abs((sum0 + change) / team0.size() + bonus - (sum1 - change) / team1.size());
                    if (d < bestDiff) {
                        bestDiff = d;
                        bestA = a;
                        bestB = b;
                    }
                }
            }
            if (bestA < 0) {
                break;
            }
            double change = value[team1.get(bestB)] - value[team0.get(bestA)];
            sum0 += change;
            sum1 -= change;
            diff = bestDiff;
            Integer moved = team0.get(bestA);
            team0.set(bestA, team1.get(bestB));
            team1.set(bestB, moved);
        }
        return List.of(team0.stream().map(players::get).toList(), team1.stream().map(players::get).toList());
    }
}
