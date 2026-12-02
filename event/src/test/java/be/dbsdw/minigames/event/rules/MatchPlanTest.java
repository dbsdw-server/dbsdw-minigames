package be.dbsdw.minigames.event.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class MatchPlanTest {
    private static List<Integer> sizes(int players) {
        return MatchPlan.sizes(players, 16, 16);
    }

    @Test
    void twoToEightPlayOneMatch() {
        for (int n = 2; n <= 8; n++) {
            assertEquals(List.of(n), sizes(n), "players " + n);
        }
    }

    @Test
    void nineToFifteenAreSpreadSoNobodySitsOut() {
        assertEquals(List.of(5, 4), sizes(9));
        assertEquals(List.of(6, 4), sizes(10));
        assertEquals(List.of(6, 5), sizes(11));
        assertEquals(List.of(6, 6), sizes(12));
        assertEquals(List.of(7, 6), sizes(13));
        assertEquals(List.of(8, 6), sizes(14));
        assertEquals(List.of(6, 5, 4), sizes(15));
    }

    @Test
    void sixteenOrMoreIsOneBigMatchUpToThirtyOne() {
        assertEquals(List.of(16), sizes(16));
        assertEquals(List.of(21), sizes(21));
        assertEquals(List.of(31), sizes(31));
    }

    @Test
    void thirtyTwoOrMoreAreTwoBigMatchesSplitEvenly() {
        assertEquals(List.of(16, 16), sizes(32));
        assertEquals(List.of(23, 22), sizes(45));
    }

    @Test
    void oneOrNoPlayerGetsNoMatch() {
        assertEquals(List.of(), sizes(0));
        assertEquals(List.of(), sizes(1));
        assertEquals(List.of(), sizes(-3));
    }

    @Test
    void aboveSixtyFourOnlySixtyFourArePlaced() {
        assertEquals(List.of(32, 32), sizes(64));
        assertEquals(List.of(32, 32), sizes(65));
        assertEquals(List.of(32, 32), sizes(500));
    }

    @Test
    void aSmallerTeamLimitSplitsABigGroupSoNoMatchIsTooBig() {
        // 8 per team: a match takes 16 at most, and 32 or more are placed.
        assertEquals(List.of(16), MatchPlan.sizes(16, 16, 8));
        assertEquals(List.of(11, 10), MatchPlan.sizes(21, 16, 8));
        assertEquals(List.of(16, 16), MatchPlan.sizes(40, 16, 8));
    }
}
