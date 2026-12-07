package be.dbsdw.minigames.watch;

import java.util.EnumMap;
import java.util.Map;

/**
 * When a checkpoint is due at each watch level: after a number of flags, or after some time since the last
 * checkpoint while flags are waiting. Also how long a player may go without a flag before dropping a level.
 */
public record Cadence(Map<WatchLevel, Step> steps, long decayMillis) {
    /** One level's thresholds. */
    public record Step(int flags, long millis) {
        public Step {
            if (flags < 1 || millis < 1) {
                throw new IllegalArgumentException("flags and time must be positive");
            }
        }
    }

    public Cadence {
        if (!steps.keySet().containsAll(java.util.EnumSet.allOf(WatchLevel.class))) {
            throw new IllegalArgumentException("every watch level needs a step");
        }
        steps = Map.copyOf(steps);
    }

    public Step step(WatchLevel level) {
        return steps.get(level);
    }

    /** Rest 10/15 min, normal 8/10 min, alert 4/2 min, close 1/1 min, decay 30 min. Rest was 20/30 in the
     * design; a live test showed one false-alarm answer then left a cheater 19 unchecked flags. */
    public static Cadence defaults() {
        Map<WatchLevel, Step> steps = new EnumMap<>(WatchLevel.class);
        steps.put(WatchLevel.REST, new Step(10, minutes(15)));
        steps.put(WatchLevel.NORMAL, new Step(8, minutes(10)));
        steps.put(WatchLevel.ALERT, new Step(4, minutes(2)));
        steps.put(WatchLevel.CLOSE, new Step(1, minutes(1)));
        return new Cadence(steps, minutes(30));
    }

    static long minutes(double minutes) {
        return Math.round(minutes * 60_000);
    }
}
