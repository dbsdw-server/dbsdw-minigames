package be.dbsdw.minigames.claims;

import java.util.Optional;

/**
 * Finds where {@code /claim escape} puts a player: the nearest column outside every claim that isn't theirs, standing
 * on a solid block with two free blocks above and nothing that hurts, as close to the start height as possible.
 * Pure: the plugin feeds it chunk snapshots.
 */
public final class EscapeSearch {
    public interface Probe {
        boolean solid(int x, int y, int z);

        boolean air(int x, int y, int z);

        /** Lava, fire, magma, cactus, powder snow, sweet berries, wither roses, campfires. */
        boolean hazard(int x, int y, int z);

        /** A claim that isn't the player's, or a region they may not enter. */
        boolean blocked(int x, int z);
    }

    private EscapeSearch() {}

    public static Optional<int[]> find(Probe p, int x, int y, int z, int radius, int minY, int maxY) {
        for (int d = 0; d <= radius; d++) {
            int[] best = null;
            long bestScore = Long.MAX_VALUE;
            for (int dx = -d; dx <= d; dx++) {
                for (int dz = -d; dz <= d; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != d) {
                        continue;
                    }
                    int cx = x + dx;
                    int cz = z + dz;
                    if (p.blocked(cx, cz)) {
                        continue;
                    }
                    int sy = standHeight(p, cx, y, cz, minY, maxY);
                    if (sy == Integer.MIN_VALUE) {
                        continue;
                    }
                    long score = ((long) dx * dx + (long) dz * dz) * 1024L + Math.abs(sy - y);
                    if (score < bestScore) {
                        bestScore = score;
                        best = new int[] {cx, sy, cz};
                    }
                }
            }
            if (best != null) {
                return Optional.of(best);
            }
        }
        return Optional.empty();
    }

    /** The standing height nearest to {@code y} in this column, or MIN_VALUE. */
    static int standHeight(Probe p, int x, int y, int z, int minY, int maxY) {
        int span = maxY - minY;
        for (int k = 0; k <= span; k++) {
            int up = y + k;
            if (fits(p, x, up, z, minY, maxY)) {
                return up;
            }
            int down = y - k;
            if (k > 0 && fits(p, x, down, z, minY, maxY)) {
                return down;
            }
            if (up > maxY && down <= minY) {
                break;
            }
        }
        return Integer.MIN_VALUE;
    }

    private static boolean fits(Probe p, int x, int y, int z, int minY, int maxY) {
        if (y - 1 < minY || y + 1 > maxY) {
            return false;
        }
        return p.solid(x, y - 1, z) && p.air(x, y, z) && p.air(x, y + 1, z)
                && !p.hazard(x, y - 1, z) && !p.hazard(x, y, z) && !p.hazard(x, y + 1, z);
    }
}
