package be.dbsdw.minigames.bridge.gate;

import be.dbsdw.minigames.travel.EventStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The gate's decisions as pure functions of the time and what the minigame server says. */
public final class GateRules {
    /** How far back transfers are counted by {@link #mayTransfer}. */
    public static final Duration LOOP_WINDOW = Duration.ofMinutes(5);
    /** A player who was transferred this many times in {@link #LOOP_WINDOW} waits at spawn with a button. */
    public static final int LOOP_LIMIT = 3;

    private GateRules() {}

    /**
     * The state after this moment. The time is survival's own clock, so OPEN at {@code latest} happens with the
     * minigame server down and without any status. A state never goes back by itself.
     *
     * @param status the last status the minigame server gave, empty when it has none (or an old one)
     */
    public static GateState next(GateState now, Instant time, Instant opensAt, Instant latest,
                                 Optional<EventStatus> status) {
        boolean over = !time.isBefore(latest) || status.map(EventStatus::opened).orElse(false);
        return switch (now) {
            case OPEN -> GateState.OPEN;
            case EVENT -> over ? GateState.OPEN : GateState.EVENT;
            // Before the opening time an "opened" status (an old event, a rehearsal) must not open survival.
            case CLOSED -> time.isBefore(opensAt) ? GateState.CLOSED : over ? GateState.OPEN : GateState.EVENT;
        };
    }

    /**
     * Whether a player may be sent to the minigames again, given their earlier successful transfers: not when
     * {@link #LOOP_LIMIT} of them happened in the last {@link #LOOP_WINDOW}.
     */
    public static boolean mayTransfer(List<Instant> earlier, Instant now) {
        long recent = earlier.stream().filter(at -> Duration.between(at, now).compareTo(LOOP_WINDOW) < 0).count();
        return recent < LOOP_LIMIT;
    }
}
