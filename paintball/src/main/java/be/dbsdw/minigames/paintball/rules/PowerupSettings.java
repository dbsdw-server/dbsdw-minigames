package be.dbsdw.minigames.paintball.rules;

import java.util.List;

/**
 * Power-up timings; {@code enabled} is the list new power-ups are picked from. Up to {@code maxActive}
 * lie on the field at once; {@code catchUp} (0..2) scales how much they lean towards the team behind.
 */
public record PowerupSettings(List<PowerupType> enabled, long respawnTicks, long rapidFireTicks, long tripleShotTicks,
                              long speedTicks, double tripleFanDegrees, int maxActive, double catchUp) {
    public PowerupSettings {
        enabled = List.copyOf(enabled);
        Settings.require(maxActive >= 1 && maxActive <= 20, "powerups.max-active must be 1-20");
        Settings.require(catchUp >= 0 && catchUp <= 2, "powerups.catch-up must be 0-2");
        Settings.require(respawnTicks >= 20, "powerups.respawn-seconds must be >= 1");
        Settings.require(rapidFireTicks >= 1 && tripleShotTicks >= 1 && speedTicks >= 1,
                "powerups durations must be > 0");
        Settings.require(tripleFanDegrees >= 0 && tripleFanDegrees <= 30, "powerups.triple-shot-fan-degrees must be 0-30");
    }

    public static PowerupSettings defaults() {
        return new PowerupSettings(List.of(PowerupType.values()), 30 * 20, 10 * 20, 8 * 20, 10 * 20, 4.0, 3, 1.0);
    }

    /** Most power-ups lying on the field at once in the event's big matches. */
    private static final int EVENT_CAP = 10;

    /**
     * How many lie on the field with this many players in the match: {@code maxActive} per 8 players (multiplied
     * first, then divided, so 30 players give 3 * 30 / 8 = 11), at most 10 and never below {@code maxActive}.
     */
    public int activeFor(int players) {
        int scaled = Math.min(EVENT_CAP, maxActive * Math.max(0, players) / 8);
        return Math.max(maxActive, scaled);
    }

    public long duration(PowerupType type) {
        return switch (type) {
            case RAPID_FIRE -> rapidFireTicks;
            case TRIPLE_SHOT -> tripleShotTicks;
            case SPEED -> speedTicks;
            case SHIELD, REPAIR -> 0;
        };
    }
}
