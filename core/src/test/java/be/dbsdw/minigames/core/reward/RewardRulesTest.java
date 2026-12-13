package be.dbsdw.minigames.core.reward;

import static be.dbsdw.minigames.core.progress.XpRules.Result.DRAW;
import static be.dbsdw.minigames.core.progress.XpRules.Result.LOSS;
import static be.dbsdw.minigames.core.progress.XpRules.Result.WIN;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RewardRulesTest {
    private final RewardRules rules = RewardRules.defaults();

    @Test
    void baseScalesWithPlayers() {
        assertEquals(50, rules.base(WIN, 2));
        assertEquals(17, rules.base(LOSS, 2));
        assertEquals(150, rules.base(WIN, 6));
        assertEquals(50, rules.base(LOSS, 6));
        assertEquals(75, rules.base(DRAW, 6));
        assertEquals(125, rules.base(WIN, 5));
    }

    @Test
    void sameOpponentsPayLess() {
        assertEquals(50, rules.amount(WIN, 2, 0, 0));
        assertEquals(50, rules.amount(WIN, 2, 1, 0));
        assertEquals(25, rules.amount(WIN, 2, 2, 0));
        assertEquals(0, rules.amount(WIN, 2, 3, 0));
    }

    @Test
    void dailyCap() {
        assertEquals(100, rules.amount(WIN, 6, 0, 2900));
        assertEquals(0, rules.amount(WIN, 6, 0, 3000));
        assertEquals(0, rules.amount(WIN, 6, 0, 3500));
    }

    @Test
    void opponentsKeyIgnoresOrder() {
        UUID a = new UUID(0, 1);
        UUID b = new UUID(0, 2);
        assertEquals(RewardRules.opponentsKey(List.of(a, b)), RewardRules.opponentsKey(List.of(b, a)));
    }
}
