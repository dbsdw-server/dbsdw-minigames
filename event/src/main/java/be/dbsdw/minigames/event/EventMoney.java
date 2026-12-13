package be.dbsdw.minigames.event;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/**
 * Survival money for an event match: a winner, a loser and a draw amount. Only players who are in the match at the
 * end get it, and only after at least {@link #MIN_SECONDS}; a match that was aborted pays nobody.
 */
public record EventMoney(long win, long loss, long draw) {
    /** A match shorter than this pays nothing. */
    public static final long MIN_SECONDS = 60;

    public EventMoney {
        if (win < 0 || loss < 0 || draw < 0) {
            throw new IllegalArgumentException("money cannot be negative");
        }
    }

    /**
     * What each player gets, in team order; players who get nothing are left out.
     *
     * @param teams   the rosters at the start
     * @param present the players still in the match at the end
     * @param winner  the winning team's index; empty on a draw
     */
    public Map<UUID, Long> amounts(List<List<UUID>> teams, Set<UUID> present, OptionalInt winner, long seconds,
                                   boolean aborted) {
        Map<UUID, Long> out = new LinkedHashMap<>();
        if (aborted || seconds < MIN_SECONDS || winner.isPresent() && winner.getAsInt() >= teams.size()) {
            return out;
        }
        for (int i = 0; i < teams.size(); i++) {
            long amount = winner.isEmpty() ? draw : winner.getAsInt() == i ? win : loss;
            if (amount <= 0) {
                continue;
            }
            for (UUID id : teams.get(i)) {
                if (present.contains(id)) {
                    out.put(id, amount);
                }
            }
        }
        return out;
    }
}
