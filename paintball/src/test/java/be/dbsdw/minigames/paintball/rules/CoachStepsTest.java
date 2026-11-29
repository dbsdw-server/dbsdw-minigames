package be.dbsdw.minigames.paintball.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.paintball.rules.BombRounds.Phase;
import be.dbsdw.minigames.paintball.rules.CoachSteps.Step;
import be.dbsdw.minigames.paintball.rules.CoachSteps.View;
import org.junit.jupiter.api.Test;

class CoachStepsTest {
    /** Attacker, live round, nothing special. */
    private static View attack() {
        return new View(Phase.LIVE, true, false, true, false, false, false, false, false, false, false);
    }

    private static View defend() {
        return new View(Phase.LIVE, false, false, true, false, false, false, false, false, false, false);
    }

    private static View with(View v, Phase phase) {
        return new View(phase, v.attacking(), v.out(), v.firstOfSide(), v.bought(), v.hasKit(), v.carrying(),
                v.bombDropped(), v.bombPlanted(), v.onSite(), v.nearBomb());
    }

    @Test
    void buyPhaseTeachesTheShopOncePerSide() {
        assertEquals(Step.BUY_FIRST, CoachSteps.step(with(attack(), Phase.BUY)));
        assertEquals(Step.BUY_KIT, CoachSteps.step(with(defend(), Phase.BUY)));
        View later = new View(Phase.BUY, true, false, false, false, false, false, false, false, false, false);
        assertEquals(Step.BUY_WAIT, CoachSteps.step(later));
        View bought = new View(Phase.BUY, true, false, true, true, false, false, false, false, false, false);
        assertEquals(Step.BUY_WAIT, CoachSteps.step(bought));
        View kit = new View(Phase.BUY, false, false, true, false, true, false, false, false, false, false);
        assertEquals(Step.BUY_WAIT, CoachSteps.step(kit));
    }

    @Test
    void attackerCarriesThenPlants() {
        View carrying = new View(Phase.LIVE, true, false, true, false, false, true, false, false, false, false);
        assertEquals(Step.CARRY, CoachSteps.step(carrying));
        View onSite = new View(Phase.LIVE, true, false, true, false, false, true, false, false, true, false);
        assertEquals(Step.PLANT, CoachSteps.step(onSite));
        View dropped = new View(Phase.LIVE, true, false, true, false, false, false, true, false, false, false);
        assertEquals(Step.FETCH, CoachSteps.step(dropped));
        assertEquals(Step.ESCORT, CoachSteps.step(attack()));
        assertEquals(Step.GUARD, CoachSteps.step(with(attack(), Phase.PLANTED)));
    }

    @Test
    void defenderGuardsThenDefuses() {
        assertEquals(Step.DEFEND, CoachSteps.step(defend()));
        assertEquals(Step.DEFUSE_GO, CoachSteps.step(with(defend(), Phase.PLANTED)));
        View near = new View(Phase.PLANTED, false, false, true, false, false, false, false, true, false, true);
        assertEquals(Step.DEFUSE, CoachSteps.step(near));
    }

    @Test
    void outAndBetweenRoundsWin() {
        View out = new View(Phase.PLANTED, false, true, true, false, false, false, false, true, false, true);
        assertEquals(Step.OUT, CoachSteps.step(out));
        assertEquals(Step.POST, CoachSteps.step(with(out, Phase.POST)));
        assertEquals(Step.POST, CoachSteps.step(with(attack(), Phase.OVER)));
    }

    @Test
    void onlyMovingStepsPointTheWay() {
        assertTrue(CoachSteps.pointsTheWay(Step.CARRY));
        assertTrue(CoachSteps.pointsTheWay(Step.DEFUSE_GO));
        assertFalse(CoachSteps.pointsTheWay(Step.PLANT));
        assertFalse(CoachSteps.pointsTheWay(Step.OUT));
    }

    @Test
    void arrowsTurnClockwise() {
        assertEquals(0, CoachSteps.arrow(0, 0));
        assertEquals(2, CoachSteps.arrow(0, 90));
        assertEquals(4, CoachSteps.arrow(0, 180));
        assertEquals(6, CoachSteps.arrow(0, -90));
        assertEquals(0, CoachSteps.arrow(350, 10));
        assertEquals(1, CoachSteps.arrow(-170, -120));
    }

    @Test
    void yawMatchesMinecraft() {
        // yaw 0 looks to +z, 90 to -x, 180 to -z, -90 to +x
        assertEquals(0, CoachSteps.yawTo(0, 0, 0, 5), 0.01);
        assertEquals(90, CoachSteps.yawTo(0, 0, -5, 0), 0.01);
        assertEquals(-90, CoachSteps.yawTo(0, 0, 5, 0), 0.01);
        assertEquals(180, Math.abs(CoachSteps.yawTo(0, 0, 0, -5)), 0.01);
    }
}
