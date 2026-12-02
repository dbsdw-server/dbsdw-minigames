package be.dbsdw.minigames.paintball.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ModeRulesTest {
    private final ModeRules event = Settings.defaults().event();

    @Test
    void eventModeTakesOneToSixteenPerTeamForFifteenMinutes() {
        assertEquals("event", event.key());
        assertEquals(1, event.minPerTeam());
        assertEquals(16, event.maxPerTeam());
        assertEquals(15 * 60 * 20, event.timeLimitTicks());
    }

    @Test
    void eventWinScoreIsEightPerPlayerOnTheBiggerTeamUpToOneTwentyEight() {
        assertEquals(64, event.winScoreFor(8));
        assertEquals(120, event.winScoreFor(15));
        assertEquals(128, event.winScoreFor(16));
        assertEquals(128, event.winScoreFor(20));
        assertEquals(8, event.winScoreFor(1));
    }

    @Test
    void theNormalModesAreUnchanged() {
        Settings defaults = Settings.defaults();
        assertEquals(30, defaults.tdm().winScoreFor(8));
        assertEquals(3, defaults.ctf().winScoreFor(8));
        assertEquals(8, defaults.tdm().maxPerTeam());
    }
}
