package be.dbsdw.minigames.event.rules;

import java.util.ArrayList;
import java.util.List;

/** How many players play in each match of a round. */
public final class MatchPlan {
    /** Small groups for 9 to 15 players: mostly even sizes, so teams come out even, and nobody sits out. */
    private static final List<List<Integer>> SMALL = List.of(List.of(5, 4), List.of(6, 4), List.of(6, 5),
            List.of(6, 6), List.of(7, 6), List.of(8, 6), List.of(6, 5, 4));
    private static final int SMALL_FIRST = 9;
    private static final int SMALL_ONE_MATCH_MAX = 8;
    private static final int BIG_MATCHES_MAX = 2;

    private MatchPlan() {}

    /**
     * Players per match. With {@code needed} players or more: big matches (one up to {@code 2 * needed - 1}
     * players, then two, split evenly; never more than a match takes, and above two full matches the rest
     * waits). With fewer, small matches. Under 2 players: no match.
     */
    public static List<Integer> sizes(int players, int needed, int maxPerTeam) {
        if (players < 2) {
            return List.of();
        }
        int perMatch = 2 * maxPerTeam;
        if (players >= needed) {
            int placed = Math.min(players, BIG_MATCHES_MAX * perMatch);
            int matches = Math.max(placed >= 2 * needed ? 2 : 1, Math.ceilDiv(placed, perMatch));
            return even(placed, matches);
        }
        if (players <= SMALL_ONE_MATCH_MAX) {
            return List.of(players);
        }
        if (players - SMALL_FIRST < SMALL.size()) {
            return SMALL.get(players - SMALL_FIRST);
        }
        return even(players, Math.ceilDiv(players, SMALL_ONE_MATCH_MAX));
    }

    /** {@code players} over {@code matches} groups, the bigger ones first. */
    private static List<Integer> even(int players, int matches) {
        List<Integer> sizes = new ArrayList<>();
        for (int i = 0; i < matches; i++) {
            sizes.add(players / matches + (i < players % matches ? 1 : 0));
        }
        return List.copyOf(sizes);
    }
}
