package be.dbsdw.minigames.core.rating;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class TeamBalanceTest {
    private final List<UUID> p = IntStream.range(0, 6).mapToObj(i -> new UUID(0, i)).toList();

    private static Set<Set<UUID>> asSets(List<List<UUID>> teams) {
        return teams.stream().map(HashSet::new).collect(Collectors.toSet());
    }

    @Test
    void balanceFourPlayers() {
        Map<UUID, Double> ratings = Map.of(p.get(0), 1400.0, p.get(1), 1200.0, p.get(2), 1000.0, p.get(3), 800.0);
        var teams = TeamBalance.split(p.subList(0, 4), ratings, 150, new Random(1));
        assertEquals(Set.of(Set.of(p.get(0), p.get(3)), Set.of(p.get(1), p.get(2))), asSets(teams));
    }

    @Test
    void threePlayersPutBestAlone() {
        Map<UUID, Double> ratings = Map.of(p.get(0), 1300.0, p.get(1), 1000.0, p.get(2), 900.0);
        var teams = TeamBalance.split(p.subList(0, 3), ratings, 150, new Random(1));
        assertEquals(2, teams.get(0).size());
        assertEquals(List.of(p.get(0)), teams.get(1));
    }

    @Test
    void sixPlayersSplitThreeThree() {
        Map<UUID, Double> ratings = new HashMap<>();
        for (int i = 0; i < 6; i++) {
            ratings.put(p.get(i), 900.0 + i * 50);
        }
        var teams = TeamBalance.split(p, ratings, 150, new Random(1));
        assertEquals(3, teams.get(0).size());
        assertEquals(3, teams.get(1).size());
    }

    @Test
    void twoPlayersOneEachAndMissingRatingIsStart() {
        var teams = TeamBalance.split(p.subList(0, 2), Map.of(), 150, new Random(1));
        assertEquals(1, teams.get(0).size());
        assertEquals(1, teams.get(1).size());
    }
}
