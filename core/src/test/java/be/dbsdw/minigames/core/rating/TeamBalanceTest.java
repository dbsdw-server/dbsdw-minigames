package be.dbsdw.minigames.core.rating;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    private static List<UUID> ids(int n) {
        return IntStream.range(0, n).mapToObj(i -> new UUID(1, i)).toList();
    }

    private static double average(List<UUID> team, Map<UUID, Double> ratings) {
        return team.stream().mapToDouble(ratings::get).average().orElseThrow();
    }

    @Test
    void bigGroupsSplitCeilAndFloorWithEveryoneOnce() {
        for (int n : new int[] {2, 5, 12, 13, 16, 21, 30, 64}) {
            List<UUID> players = ids(n);
            Map<UUID, Double> ratings = new HashMap<>();
            Random random = new Random(n);
            players.forEach(id -> ratings.put(id, 800 + random.nextDouble() * 800));
            var teams = TeamBalance.split(players, ratings, 150, new Random(n));
            assertEquals(2, teams.size(), "teams for " + n);
            assertEquals((n + 1) / 2, teams.get(0).size(), "big team for " + n);
            assertEquals(n / 2, teams.get(1).size(), "small team for " + n);
            Set<UUID> all = new HashSet<>(teams.get(0));
            all.addAll(teams.get(1));
            assertEquals(new HashSet<>(players), all, "everyone once for " + n);
        }
    }

    @Test
    void sixteenEvenlySpacedRatingsDifferByAtMostTwentyFive() {
        List<UUID> players = ids(16);
        Map<UUID, Double> ratings = new HashMap<>();
        for (int i = 0; i < 16; i++) {
            ratings.put(players.get(i), 800.0 + 50 * i);
        }
        for (long seed = 0; seed < 20; seed++) {
            var teams = TeamBalance.split(players, ratings, 150, new Random(seed));
            assertTrue(Math.abs(average(teams.get(0), ratings) - average(teams.get(1), ratings)) <= 25, "seed " + seed);
        }
    }

    @Test
    void swapsNeverLeaveTheTeamsWorseThanTheDraft() {
        // Wildly uneven ratings: the swaps must end and the result is at least as even as a plain halving.
        List<UUID> players = ids(30);
        Map<UUID, Double> ratings = new HashMap<>();
        for (int i = 0; i < 30; i++) {
            ratings.put(players.get(i), i < 3 ? 3000.0 : 900.0 + i);
        }
        var teams = TeamBalance.split(players, ratings, 150, new Random(7));
        double balanced = Math.abs(average(teams.get(0), ratings) - average(teams.get(1), ratings));
        double naive = Math.abs(average(players.subList(0, 15), ratings) - average(players.subList(15, 30), ratings));
        assertTrue(balanced < naive, balanced + " vs " + naive);
    }

    @Test
    void extraPlayerBonusKeepsTheStarOnTheSmallerTeam() {
        // 13 players, one star: the bigger team counts 150 stronger, so the star is on the team of 6.
        List<UUID> players = ids(13);
        Map<UUID, Double> ratings = new HashMap<>();
        players.forEach(id -> ratings.put(id, 1000.0));
        ratings.put(players.get(0), 2000.0);
        var teams = TeamBalance.split(players, ratings, 150, new Random(3));
        assertEquals(7, teams.get(0).size());
        assertTrue(teams.get(1).contains(players.get(0)));
    }

    @Test
    void identicalRatingsStillEnd() {
        List<UUID> players = ids(40);
        var teams = TeamBalance.split(players, Map.of(), 150, new Random(1));
        assertEquals(20, teams.get(0).size());
        assertEquals(20, teams.get(1).size());
    }

    @Test
    void oneOrNoPlayerIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> TeamBalance.split(ids(1), Map.of(), 150, new Random(1)));
        assertThrows(IllegalArgumentException.class, () -> TeamBalance.split(List.of(), Map.of(), 150, new Random(1)));
    }
}
