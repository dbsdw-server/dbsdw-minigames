package be.dbsdw.minigames.core.arena;

import static be.dbsdw.minigames.core.arena.ArenaFixtures.CTF;
import static be.dbsdw.minigames.core.arena.ArenaFixtures.TDM;
import static be.dbsdw.minigames.core.arena.ArenaFixtures.pos;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ArenaPoolTest {
    @Test
    void reservedArenaIsNotOfferedAgain() {
        ArenaPool pool = new ArenaPool(List.of(ArenaFixtures.tdmArena("a")));
        Random rnd = new Random(1);
        assertTrue(pool.reserve(TDM, rnd).isPresent());
        assertTrue(pool.isBusy("a"));
        assertTrue(pool.reserve(TDM, rnd).isEmpty());
        pool.release("a");
        assertTrue(pool.reserve(TDM, rnd).isPresent());
    }

    @Test
    void onlyFittingArenasAreReserved() {
        ArenaDefinition ctfOnly = ArenaFixtures.bounded("c").withModes(Set.of(CTF.key()))
                .withSpawn(0, pos(5, 65, 5)).withSpawn(1, pos(50, 65, 5))
                .withFlag(0, pos(2, 65, 20)).withFlag(1, pos(57, 65, 20));
        ArenaPool pool = new ArenaPool(List.of(ctfOnly, ArenaFixtures.tdmArena("t")));
        Random rnd = new Random(1);
        for (int i = 0; i < 20; i++) {
            assertEquals("t", pool.reserve(TDM, rnd).orElseThrow().name());
            pool.release("t");
        }
    }

    @Test
    void holdingByNameIgnoresModesAndKeepsMatchesOut() {
        ArenaPool pool = new ArenaPool(List.of(ArenaFixtures.tdmArena("a")));
        assertEquals("a", pool.reserve("a").orElseThrow().name());
        assertTrue(pool.reserve(TDM, new Random(1)).isEmpty());
        assertTrue(pool.reserve("a").isEmpty());
        assertTrue(pool.reserve("missing").isEmpty());
        pool.release("a");
        assertTrue(pool.reserve(TDM, new Random(1)).isPresent());
    }

    @Test
    void anyFitsIgnoresBusy() {
        ArenaPool pool = new ArenaPool(List.of(ArenaFixtures.tdmArena("a")));
        pool.reserve(TDM, new Random(1));
        assertTrue(pool.anyFits(TDM));
        assertFalse(pool.anyFits(CTF));
    }

    @Test
    void reserveByNameRefusesBusyAndUnfitting() {
        ArenaPool pool = new ArenaPool(List.of(ArenaFixtures.tdmArena("a"), ArenaFixtures.tdmArena("b")));
        assertEquals("b", pool.reserve("b", TDM).orElseThrow().name());
        assertTrue(pool.isBusy("b"));
        assertTrue(pool.reserve("b", TDM).isEmpty());
        assertTrue(pool.reserve("a", CTF).isEmpty());
        assertFalse(pool.isBusy("a"));
        assertTrue(pool.reserve("nope", TDM).isEmpty());
    }

    @Test
    void randomReserveTakesTheLeastRecentlyUsedArena() {
        ArenaPool pool = new ArenaPool(List.of(ArenaFixtures.tdmArena("a"), ArenaFixtures.tdmArena("b")));
        Random rnd = new Random(1);
        String previous = pool.reserve(TDM, rnd).orElseThrow().name();
        pool.release(previous);
        for (int i = 0; i < 20; i++) {
            String next = pool.reserve(TDM, rnd).orElseThrow().name();
            assertFalse(next.equals(previous), "round " + i + " repeated " + next);
            pool.release(next);
            previous = next;
        }
    }

    @Test
    void namedReserveCountsAsUse() {
        ArenaPool pool = new ArenaPool(List.of(ArenaFixtures.tdmArena("a"), ArenaFixtures.tdmArena("b")));
        pool.reserve("a", TDM);
        pool.release("a");
        assertEquals("b", pool.reserve(TDM, new Random(1)).orElseThrow().name());
    }

    @Test
    void unusedArenasAreDrawnAtRandom() {
        Set<String> first = new java.util.HashSet<>();
        for (int seed = 0; seed < 20; seed++) {
            ArenaPool pool = new ArenaPool(List.of(ArenaFixtures.tdmArena("a"), ArenaFixtures.tdmArena("b")));
            first.add(pool.reserve(TDM, new java.util.SplittableRandom(seed)).orElseThrow().name());
        }
        assertEquals(Set.of("a", "b"), first);
    }
}
