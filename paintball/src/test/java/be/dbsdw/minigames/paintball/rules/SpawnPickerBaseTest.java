package be.dbsdw.minigames.paintball.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Respawning on a map with a base: the base first, the nearest safe edge spawn when an enemy is in it. */
class SpawnPickerBaseTest {
    // two base spawns around x 10, z 90; edge spawns north (z 50, 20) and south (z 130, 160)
    private static final List<double[]> SPAWNS = List.of(
            new double[] {10, 0, 85}, new double[] {10, 0, 95},
            new double[] {10, 0, 50}, new double[] {10, 0, 20}, new double[] {10, 0, 130}, new double[] {10, 0, 160});

    private static Set<Integer> picks(List<double[]> enemies) {
        Set<Integer> picked = new HashSet<>();
        Random rng = new Random(7);
        for (int i = 0; i < 300; i++) {
            picked.add(SpawnPicker.pick(SPAWNS, 2, enemies, rng));
        }
        return picked;
    }

    @Test
    void noEnemyNearTheBaseMeansABaseSpawn() {
        assertEquals(Set.of(0, 1), picks(List.of(new double[] {120, 0, 90})));
    }

    @Test
    void noEnemiesAtAllMeansABaseSpawn() {
        assertEquals(Set.of(0, 1), picks(List.of()));
    }

    @Test
    void enemyInTheBaseSendsPlayersToTheNearestSafeEdgeSpawn() {
        // the enemy stands in the yard: z 50 and z 130 are both 40 away from the base, z 20 and 160 are further
        assertEquals(Set.of(2, 4), picks(List.of(new double[] {12, 0, 90})));
    }

    @Test
    void anEdgeSpawnNearAnEnemyIsSkipped() {
        // one enemy in the base, another next to the north edge spawn: the south one is the nearest safe spot
        assertEquals(Set.of(4), picks(List.of(new double[] {12, 0, 90}, new double[] {12, 0, 52})));
    }

    @Test
    void enemyJustOutsideTheBaseRadiusStillAllowsTheBase() {
        // 14 blocks from the nearest base spawn: outside BASE_RADIUS (12)
        assertEquals(Set.of(0, 1), picks(List.of(new double[] {24, 0, 95})));
    }

    @Test
    void nowhereSafeFallsBackToTheFurthestSpawn() {
        List<double[]> everywhere = List.of(new double[] {10, 0, 90}, new double[] {10, 0, 40}, new double[] {10, 0, 25},
                new double[] {10, 0, 135}, new double[] {10, 0, 158});
        Set<Integer> picked = picks(everywhere);
        assertTrue(picked.size() == 1 && picked.contains(SpawnPicker.safest(SPAWNS, everywhere, new Random(1))),
                "the plain furthest-from-enemies rule: " + picked);
    }

    @Test
    void withoutABaseTheOldRuleApplies() {
        List<double[]> enemies = List.of(new double[] {2, 0, 0});
        List<double[]> spawns = List.of(new double[] {0, 0, 0}, new double[] {30, 0, 0}, new double[] {31, 0, 2});
        Set<Integer> picked = new HashSet<>();
        Random rng = new Random(4);
        for (int i = 0; i < 200; i++) {
            picked.add(SpawnPicker.pick(spawns, 0, enemies, rng));
        }
        assertEquals(Set.of(1, 2), picked);
    }
}
