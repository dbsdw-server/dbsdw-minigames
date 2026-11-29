package be.dbsdw.minigames.paintball.rules;

/**
 * The guided bomb match (/tutorial): what the player should do right now, from what the match looks
 * like for them. The coach shows the step's task in a boss bar and explains it once in chat.
 */
public final class CoachSteps {
    public enum Step {
        /** Buy phase of the first round the player attacks: open the shop and buy something. */
        BUY_FIRST,
        /** Buy phase of the first round the player defends: a defuse kit makes defusing quicker. */
        BUY_KIT,
        /** Any other buy phase, or the player already bought: wait for the round to start. */
        BUY_WAIT,
        /** Attacking with the bomb: walk to the site. */
        CARRY,
        /** Attacking with the bomb on the site: sneak to plant. */
        PLANT,
        /** Attacking, the bomb lies on the ground: pick it up. */
        FETCH,
        /** Attacking, a teammate carries the bomb: go with them to the site. */
        ESCORT,
        /** Attacking, the bomb is planted: guard it until it goes off. */
        GUARD,
        /** Defending, nothing planted: guard the site. */
        DEFEND,
        /** Defending, the bomb is planted elsewhere: run to it. */
        DEFUSE_GO,
        /** Defending next to the planted bomb: sneak to defuse. */
        DEFUSE,
        /** Out for the rest of the round. */
        OUT,
        /** Between rounds. */
        POST
    }

    /**
     * What the coach sees of the match for one player.
     *
     * @param firstOfSide   this is the first round the player plays on this side (attack or defence)
     * @param bought        the player spent money in this buy phase
     * @param hasKit        the player owns a defuse kit
     * @param carrying      the player carries the bomb
     * @param bombDropped   the bomb lies on the ground
     * @param bombPlanted   the bomb is planted
     * @param onSite        the player stands on a bomb site
     * @param nearBomb      the player is close enough to the planted bomb to defuse it
     */
    public record View(BombRounds.Phase phase, boolean attacking, boolean out, boolean firstOfSide, boolean bought,
                       boolean hasKit, boolean carrying, boolean bombDropped, boolean bombPlanted, boolean onSite,
                       boolean nearBomb) {}

    private CoachSteps() {
    }

    public static Step step(View v) {
        switch (v.phase()) {
            case POST, OVER -> {
                return Step.POST;
            }
            case BUY -> {
                if (!v.firstOfSide() || v.bought()) {
                    return Step.BUY_WAIT;
                }
                if (v.attacking()) {
                    return Step.BUY_FIRST;
                }
                return v.hasKit() ? Step.BUY_WAIT : Step.BUY_KIT;
            }
            default -> {
            }
        }
        if (v.out()) {
            return Step.OUT;
        }
        boolean planted = v.phase() == BombRounds.Phase.PLANTED || v.bombPlanted();
        if (v.attacking()) {
            if (planted) {
                return Step.GUARD;
            }
            if (v.carrying()) {
                return v.onSite() ? Step.PLANT : Step.CARRY;
            }
            return v.bombDropped() ? Step.FETCH : Step.ESCORT;
        }
        if (planted) {
            return v.nearBomb() ? Step.DEFUSE : Step.DEFUSE_GO;
        }
        return Step.DEFEND;
    }

    /** Whether the step's boss bar points the way (an arrow and the distance to a target). */
    public static boolean pointsTheWay(Step step) {
        return switch (step) {
            case CARRY, FETCH, ESCORT, DEFEND, DEFUSE_GO -> true;
            default -> false;
        };
    }

    /**
     * One of eight arrows for a target at {@code targetYaw} (degrees, Minecraft yaw) seen by someone
     * looking along {@code yaw}: index 0 straight ahead, then clockwise (2 right, 4 behind, 6 left).
     */
    public static int arrow(float yaw, float targetYaw) {
        double rel = ((targetYaw - yaw) % 360 + 360) % 360;
        return (int) Math.round(rel / 45.0) % 8;
    }

    /** Minecraft yaw (0 = +z, 90 = -x) of the direction from (x, z) to (tx, tz). */
    public static float yawTo(double x, double z, double tx, double tz) {
        return (float) Math.toDegrees(Math.atan2(-(tx - x), tz - z));
    }
}
