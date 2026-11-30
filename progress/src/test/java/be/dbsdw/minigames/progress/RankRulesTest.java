package be.dbsdw.minigames.progress;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import org.junit.jupiter.api.Test;

class RankRulesTest {
    private static StatSource stats(long hours, int advancements) {
        return new StatSource() {
            @Override
            public long statistic(String stat, String subject) {
                return "PLAY_ONE_MINUTE".equals(stat) ? hours * 72_000 : 0;
            }

            @Override
            public boolean advancement(String key) {
                return false;
            }

            @Override
            public int advancementsDone() {
                return advancements;
            }
        };
    }

    private final RankRules rules = new RankRules(Map.of(
            Rank.APPRENTICE, new RankRules.Need(3, 10),
            Rank.SKILLED, new RankRules.Need(12, 25),
            Rank.EXPERT, new RankRules.Need(36, 45),
            Rank.MASTER, new RankRules.Need(100, 70)));

    @Test
    void newPlayerIsBeginner() {
        assertEquals(Rank.BEGINNER, rules.rank(stats(0, 0)));
    }

    @Test
    void grinderIsPlacedAtTheirRankAtOnce() {
        assertEquals(Rank.EXPERT, rules.rank(stats(50, 50)));
    }

    @Test
    void bothNeedsMustBeMet() {
        assertEquals(Rank.APPRENTICE, rules.rank(stats(200, 24)));
        assertEquals(Rank.BEGINNER, rules.rank(stats(2, 70)));
    }

    @Test
    void towardsNextIsTheMeanOfBothFractions() {
        // apprentice -> skilled needs 12 h and 25 adv: 6/12 = .5, 25/25 = 1
        assertEquals(0.75, rules.towardsNext(stats(6, 25)), 1e-9);
        assertEquals(1.0, rules.towardsNext(stats(500, 500)), 1e-9);
    }

    @Test
    void missingRankCannotBeReached() {
        RankRules partial = new RankRules(Map.of(Rank.APPRENTICE, new RankRules.Need(1, 1)));
        assertEquals(Rank.APPRENTICE, partial.rank(stats(10_000, 10_000)));
    }

    @Test
    void numbersUseDotsForThousands() {
        assertEquals("0", Numbers.format(0));
        assertEquals("999", Numbers.format(999));
        assertEquals("12.345", Numbers.format(12_345));
        assertEquals("1.000.000", Numbers.format(1_000_000));
    }
}
