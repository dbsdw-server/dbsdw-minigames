package be.dbsdw.minigames.tips;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PacerTest {
    private static final Pacer.Now READY = new Pacer.Now(600, false, false);

    private static TipState played(long seconds) {
        TipState state = new TipState();
        state.addActive(seconds);
        return state;
    }

    private static String next(TipState state, Pacer.Now now, List<String> queued) {
        return Pacer.next(state, now, queued, t -> true).map(Tip::id).orElse(null);
    }

    @Test
    void nothingRightAfterLogin() {
        assertEquals(null, next(played(5000), new Pacer.Now(179, false, false), List.of("back")));
        assertEquals("back", next(played(5000), new Pacer.Now(180, false, false), List.of("back")));
    }

    @Test
    void nothingWhileAfkOrFighting() {
        assertEquals(null, next(played(5000), new Pacer.Now(600, true, false), List.of("back")));
        assertEquals(null, next(played(5000), new Pacer.Now(600, false, true), List.of("back")));
    }

    @Test
    void fifteenActiveMinutesBetweenTips() {
        TipState state = played(5000);
        state.markShown("back");
        state.addActive(899);
        assertEquals(null, next(state, READY, List.of("sethome")));
        state.addActive(1);
        assertEquals("sethome", next(state, READY, List.of("sethome")));
    }

    @Test
    void momentBeforeLadderAndLadderInOrder() {
        TipState state = played(5000);
        assertEquals("sell", next(state, READY, List.of("sell")));
        assertEquals("student", next(state, READY, List.of()));
        state.markDone("student");
        assertEquals("order", next(state, READY, List.of()));
    }

    @Test
    void noLadderForNewPlayers() {
        assertEquals(null, next(played(599), READY, List.of()));
        assertEquals("student", next(played(600), READY, List.of()));
    }

    @Test
    void doneTipNeverAndNotDoneOnceMoreMuchLater() {
        TipState state = played(5000);
        state.markDone("back");
        assertEquals(Optional.empty(), Pacer.next(state, READY, List.of("back"), t -> t.id().equals("back")));

        TipState shown = played(5000);
        shown.markShown("sethome");
        shown.addActive(Pacer.RETRY - 1);
        assertFalse(Pacer.eligible(shown, "sethome"));
        shown.addActive(1);
        assertTrue(Pacer.eligible(shown, "sethome"));
        shown.markShown("sethome");
        shown.addActive(Pacer.RETRY * 5);
        assertFalse(Pacer.eligible(shown, "sethome"));
    }

    @Test
    void tipsThePlayerCannotUseAreSkipped() {
        TipState state = played(5000);
        Optional<Tip> tip = Pacer.next(state, READY, List.of("tpa", "shop"), t -> !t.id().equals("tpa"));
        assertEquals("shop", tip.map(Tip::id).orElse(null));
    }
}
