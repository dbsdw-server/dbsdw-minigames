package be.dbsdw.minigames.paintball.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WarmupBoardTest {
    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();
    private final UUID c = UUID.randomUUID();

    private WarmupBoard board() {
        WarmupBoard board = new WarmupBoard(3);
        board.enter(a, "Ann");
        board.enter(b, "Bob");
        board.enter(c, "Cas");
        return board;
    }

    @Test
    void outAfterThreeHitsCountsAKill() {
        WarmupBoard board = board();
        assertFalse(board.hit(a, b).out());
        assertFalse(board.hit(c, b).out());
        WarmupBoard.Hit third = board.hit(a, b);
        assertTrue(third.out());
        assertEquals(1, third.streak());
        assertEquals(1, board.kills(a));
        assertEquals(0, board.kills(c));
        assertEquals(0, board.hitsTaken(b));
    }

    @Test
    void ownPaintDoesNothing() {
        WarmupBoard board = board();
        for (int i = 0; i < 5; i++) {
            assertFalse(board.hit(a, a).out());
        }
        assertEquals(0, board.hitsTaken(a));
    }

    @Test
    void streaksGrowAndEndWhenOutOrLeaving() {
        WarmupBoard board = board();
        for (int i = 0; i < 3; i++) {
            for (int h = 0; h < 2; h++) {
                board.hit(a, b);
            }
            WarmupBoard.Hit hit = board.hit(a, b);
            assertEquals(i + 1, hit.streak());
            assertEquals(i == 2, hit.announce());
        }
        for (int h = 0; h < 3; h++) {
            board.hit(b, a);
        }
        assertEquals(1, board.hit(a, c).streak() + board.hit(a, c).streak() + board.hit(a, c).streak());
        board.leave(a);
        board.enter(a, "Ann");
        for (int h = 0; h < 2; h++) {
            board.hit(a, b);
        }
        assertEquals(1, board.hit(a, b).streak());
        assertEquals(5, board.kills(a));
    }

    @Test
    void rankingMostKillsFirstWithoutZeroes() {
        WarmupBoard board = board();
        for (int k = 0; k < 2; k++) {
            for (int h = 0; h < 3; h++) {
                board.hit(b, c);
            }
        }
        for (int h = 0; h < 3; h++) {
            board.hit(a, c);
        }
        List<WarmupBoard.Line> ranking = board.ranking();
        assertEquals(2, ranking.size());
        assertEquals("Bob", ranking.get(0).name());
        assertEquals(2, ranking.get(0).kills());
        assertEquals("Ann", ranking.get(1).name());
    }

    @Test
    void spawnFarFromOthers() {
        List<double[]> spawns = List.of(new double[] {0, 0, 0}, new double[] {10, 0, 0}, new double[] {20, 0, 0},
                new double[] {30, 0, 0}, new double[] {100, 0, 0});
        List<double[]> others = List.of(new double[] {0, 0, 1});
        Random rnd = new Random(7);
        for (int i = 0; i < 50; i++) {
            int pick = WarmupBoard.pickSpawn(spawns, others, rnd);
            assertTrue(pick >= 2, "picked " + pick);
        }
        assertTrue(WarmupBoard.pickSpawn(spawns, List.of(), rnd) < spawns.size());
    }
}
