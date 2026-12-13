package be.dbsdw.minigames.paintball.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Respawn point choice: the team spawn furthest from the nearest living enemy, so a player is not
 * put straight back in someone's sights. Spawns within {@link #SLACK} blocks of the best one count as
 * equally good and one of them is picked at random, so respawns stay a little unpredictable.
 *
 * <p>On a map with a base ({@link #pick} with {@code baseCount > 0}, the first spawns are the base): a
 * player spawns in the base unless a living enemy is within {@link #BASE_RADIUS} of a base spawn. Then
 * the player goes to the edge spawn nearest to the base that has no enemy within {@link #SAFE_RADIUS},
 * so they are close to the fight but not in someone's sights. With no such spawn, the plain rule.
 */
public final class SpawnPicker {
    static final double SLACK = 4;
    static final double BASE_RADIUS = 12;
    static final double SAFE_RADIUS = 20;

    private SpawnPicker() {
    }

    /** @param spawns {x, y, z} per spawn; @param enemies {x, y, z} per living enemy. Returns an index. */
    public static int safest(List<double[]> spawns, List<double[]> enemies, RandomGenerator rng) {
        if (spawns.size() == 1 || enemies.isEmpty()) {
            return rng.nextInt(spawns.size());
        }
        double[] score = new double[spawns.size()];
        double best = 0;
        for (int i = 0; i < spawns.size(); i++) {
            double nearest = Double.POSITIVE_INFINITY;
            for (double[] e : enemies) {
                double[] s = spawns.get(i);
                double dx = s[0] - e[0];
                double dy = s[1] - e[1];
                double dz = s[2] - e[2];
                nearest = Math.min(nearest, Math.sqrt(dx * dx + dy * dy + dz * dz));
            }
            score[i] = nearest;
            best = Math.max(best, nearest);
        }
        List<Integer> good = new ArrayList<>();
        for (int i = 0; i < score.length; i++) {
            if (score[i] >= best - SLACK) {
                good.add(i);
            }
        }
        return good.get(rng.nextInt(good.size()));
    }

    /**
     * @param spawns {x, y, z} per spawn, the base spawns first; @param baseCount how many of them are base
     * spawns (0: no base, the plain {@link #safest} rule); @param enemies {x, y, z} per living enemy.
     */
    public static int pick(List<double[]> spawns, int baseCount, List<double[]> enemies, RandomGenerator rng) {
        if (baseCount <= 0 || baseCount >= spawns.size()) {
            return safest(spawns, enemies, rng);
        }
        List<double[]> base = spawns.subList(0, baseCount);
        boolean threatened = false;
        for (double[] s : base) {
            threatened |= nearest(s, enemies) < BASE_RADIUS;
        }
        if (!threatened) {
            return safest(base, enemies, rng);
        }
        double[] centre = new double[3];
        for (double[] s : base) {
            for (int k = 0; k < 3; k++) {
                centre[k] += s[k] / baseCount;
            }
        }
        double best = Double.POSITIVE_INFINITY;
        double[] away = new double[spawns.size()];
        for (int i = baseCount; i < spawns.size(); i++) {
            away[i] = nearest(spawns.get(i), enemies) >= SAFE_RADIUS ? distance(spawns.get(i), centre) : Double.NaN;
            if (!Double.isNaN(away[i])) {
                best = Math.min(best, away[i]);
            }
        }
        if (best == Double.POSITIVE_INFINITY) {
            return safest(spawns, enemies, rng);
        }
        List<Integer> good = new ArrayList<>();
        for (int i = baseCount; i < spawns.size(); i++) {
            if (!Double.isNaN(away[i]) && away[i] <= best + SLACK) {
                good.add(i);
            }
        }
        return good.get(rng.nextInt(good.size()));
    }

    private static double nearest(double[] spot, List<double[]> enemies) {
        double n = Double.POSITIVE_INFINITY;
        for (double[] e : enemies) {
            n = Math.min(n, distance(spot, e));
        }
        return n;
    }

    private static double distance(double[] a, double[] b) {
        double dx = a[0] - b[0];
        double dy = a[1] - b[1];
        double dz = a[2] - b[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
