package be.dbsdw.minigames.core.api;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/** Told once when a match started through {@link EventHooks#start} is over. */
@FunctionalInterface
public interface MatchEnd {
    /**
     * Called once per started match, on the main thread, after the match is closed: the arena is free and the
     * players still online are back in the lobby. Not called when the server stops ({@code MatchManager.shutdown}),
     * so a saved event still has its round. An exception thrown here is logged and changes nothing else.
     *
     * @param teams   the rosters at the start, players who left included
     * @param present the players still in the match when it was decided (those who left earlier are not in it)
     * @param winner  the winning team's index; empty on a draw or abort
     * @param seconds how long the match ran
     * @param aborted the match stopped without a result (game error, game disabled, no result to continue later)
     */
    void ended(List<List<UUID>> teams, Set<UUID> present, OptionalInt winner, long seconds, boolean aborted);

    /**
     * One thing that happened in the match (a hit, a flag, a score), told as it happens, on the main thread, only
     * for matches started through {@link EventHooks#start}. Values are strings, numbers or booleans. The default
     * ignores it. An exception thrown here is logged and changes nothing else.
     *
     * @param tick the match's own tick count, 20 per second
     */
    default void record(long tick, String type, Map<String, Object> fields) {
    }
}
