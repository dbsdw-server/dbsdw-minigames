package be.dbsdw.minigames.core.match;

import be.dbsdw.minigames.core.progress.XpRules;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/**
 * What a finished public match means for ratings and money: {@code teams} are the rosters at the
 * start (players who left stay in, so their rating takes the result), {@code paid} only the players
 * still in the match at the end, with their result.
 */
public record PublicResult(List<List<UUID>> teams, Map<UUID, XpRules.Result> paid, OptionalInt winner) {
    public PublicResult {
        teams = teams.stream().map(List::copyOf).toList();
        paid = Map.copyOf(paid);
    }

    public static PublicResult of(List<List<UUID>> startTeams, Set<UUID> presentAtEnd, OptionalInt winner) {
        Map<UUID, XpRules.Result> paid = new LinkedHashMap<>();
        for (int t = 0; t < startTeams.size(); t++) {
            for (UUID id : startTeams.get(t)) {
                if (!presentAtEnd.contains(id)) {
                    continue;
                }
                paid.put(id, winner.isEmpty() ? XpRules.Result.DRAW
                        : winner.getAsInt() == t ? XpRules.Result.WIN : XpRules.Result.LOSS);
            }
        }
        return new PublicResult(startTeams, paid, winner);
    }

    /** How many players started the match. */
    public int players() {
        return teams.stream().mapToInt(List::size).sum();
    }

    /** The players of the other teams at the start. */
    public List<UUID> opponents(UUID player) {
        return teams.stream().filter(t -> !t.contains(player)).flatMap(List::stream).toList();
    }
}
