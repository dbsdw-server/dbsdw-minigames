package be.dbsdw.minigames.watch;

import java.util.Set;

/**
 * What was going on around a player when Vulcan flagged them, measured by the plugin on the player's own
 * region thread. Numbers the plugin cannot know are {@link Double#NaN} or -1.
 *
 * @param ping        the ping the server reports, in ms
 * @param transactionPing Vulcan's transaction ping, in ms (a gap to {@code ping} points at lag)
 * @param tps         server TPS as Vulcan sees it
 * @param brand       client brand, e.g. {@code vanilla} or {@code fabric}
 * @param protocol    client protocol version from ViaVersion, -1 without it
 * @param gamemode    survival, creative, ...
 * @param situation   excuses present right now, e.g. {@code knockback}, {@code ice}, {@code elytra}
 * @param horizontalSpeed blocks per tick over the last move
 * @param maxSpeed    a generous allowed maximum for that move (sprint jump, speed effect, ice)
 * @param deltaY      vertical movement over the last move
 * @param onGround    the ground state the client sent
 * @param reach       distance to the last hit target within 1 s, NaN if none
 * @param cps         clicks per second as Vulcan counts them
 * @param yawSnap     biggest yaw change between two moves in the last second, in degrees
 * @param world       the world the player was in, or {@code unknown}
 * @param x           the player's position at the flag (NaN if unknown)
 * @param y           the player's position at the flag (NaN if unknown)
 * @param z           the player's position at the flag (NaN if unknown)
 */
public record FlagContext(
        int ping,
        int transactionPing,
        double tps,
        String brand,
        int protocol,
        String gamemode,
        Set<String> situation,
        double horizontalSpeed,
        double maxSpeed,
        double deltaY,
        boolean onGround,
        double reach,
        double cps,
        double yawSnap,
        String world,
        double x,
        double y,
        double z) {

    public FlagContext {
        situation = Set.copyOf(situation);
    }

    /** A context with nothing known, for tests and for flags on players who already left. */
    public static FlagContext unknown() {
        return new FlagContext(-1, -1, Double.NaN, "unknown", -1, "unknown", Set.of(),
                Double.NaN, Double.NaN, Double.NaN, false, Double.NaN, Double.NaN, Double.NaN,
                "unknown", Double.NaN, Double.NaN, Double.NaN);
    }
}
