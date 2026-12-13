package be.dbsdw.minigames.paintball.rules;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * The warm-up's rules without Bukkit: hits until a player is out, kills and kill streaks per player, the ranking,
 * and where a player comes back in (the spawn furthest from everyone else).
 */
public final class WarmupBoard {
    /** Streaks that are announced to everyone in the warm-up. */
    public static final Set<Integer> ANNOUNCED_STREAKS = Set.of(3, 5, 8, 10, 15, 20, 25, 30);

    /** A player's line in the ranking. */
    public record Line(UUID player, String name, int kills) {
    }

    /** What a hit did. {@code streak} is the shooter's streak after a kill (0 when nobody went out). */
    public record Hit(boolean out, int streak) {
        public boolean announce() {
            return out && ANNOUNCED_STREAKS.contains(streak);
        }
    }

    private final int hitsToOut;
    private final Map<UUID, Integer> taken = new HashMap<>();
    private final Map<UUID, Integer> kills = new LinkedHashMap<>();
    private final Map<UUID, Integer> streaks = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();

    public WarmupBoard(int hitsToOut) {
        this.hitsToOut = Math.max(1, hitsToOut);
    }

    /** A player walks in (or back in): no hits taken, no streak. Kills of an earlier visit stay. */
    public void enter(UUID player, String name) {
        names.put(player, name);
        taken.remove(player);
        streaks.remove(player);
    }

    /** A player walks out: the streak ends; the kills stay for the ranking. */
    public void leave(UUID player) {
        taken.remove(player);
        streaks.remove(player);
    }

    /** {@code shooter} paints {@code victim}; the victim is out after {@link #hitsToOut} hits. */
    public Hit hit(UUID shooter, UUID victim) {
        if (shooter.equals(victim)) {
            return new Hit(false, 0);
        }
        int now = taken.merge(victim, 1, Integer::sum);
        if (now < hitsToOut) {
            return new Hit(false, 0);
        }
        taken.remove(victim);
        streaks.remove(victim);
        kills.merge(shooter, 1, Integer::sum);
        return new Hit(true, streaks.merge(shooter, 1, Integer::sum));
    }

    public int kills(UUID player) {
        return kills.getOrDefault(player, 0);
    }

    public int hitsTaken(UUID player) {
        return taken.getOrDefault(player, 0);
    }

    /** Players with at least one kill, most kills first; equal kills keep the order of their first kill. */
    public List<Line> ranking() {
        List<Line> lines = new ArrayList<>();
        kills.forEach((id, n) -> {
            if (n > 0) {
                lines.add(new Line(id, names.getOrDefault(id, "?"), n));
            }
        });
        lines.sort(Comparator.comparingInt(Line::kills).reversed());
        return lines;
    }

    /**
     * The spawn to come back at: of every spawn, the one whose nearest other player is furthest away, a random
     * one of the best three so players do not always land on the same spot. With nobody else in, a random spawn.
     *
     * @param spawns candidate points as {x, y, z}
     * @param others the other players' positions as {x, y, z}
     * @return an index into {@code spawns}
     */
    public static int pickSpawn(List<double[]> spawns, List<double[]> others, RandomGenerator rnd) {
        if (spawns.isEmpty()) {
            throw new IllegalArgumentException("no spawns");
        }
        if (others.isEmpty()) {
            return rnd.nextInt(spawns.size());
        }
        List<Integer> order = new ArrayList<>();
        double[] nearest = new double[spawns.size()];
        for (int i = 0; i < spawns.size(); i++) {
            double best = Double.MAX_VALUE;
            for (double[] o : others) {
                double dx = spawns.get(i)[0] - o[0];
                double dy = spawns.get(i)[1] - o[1];
                double dz = spawns.get(i)[2] - o[2];
                best = Math.min(best, dx * dx + dy * dy + dz * dz);
            }
            nearest[i] = best;
            order.add(i);
        }
        order.sort(Comparator.comparingDouble((Integer i) -> nearest[i]).reversed());
        return order.get(rnd.nextInt(Math.min(3, order.size())));
    }
}
