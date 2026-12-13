package be.dbsdw.minigames.core.rating;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

class RatingMathTest {
    private static Rating r(double value, int matches) {
        return new Rating(value, matches);
    }

    @Test
    void equalTeamsWinnerGainsSixteen() {
        var out = RatingMath.update(List.of(List.of(r(1000, 20)), List.of(r(1000, 20))), OptionalInt.of(0));
        assertEquals(1016, out.get(0).get(0).value(), 1e-9);
        assertEquals(984, out.get(1).get(0).value(), 1e-9);
        assertEquals(21, out.get(0).get(0).matches());
    }

    @Test
    void newPlayerMovesDouble() {
        var out = RatingMath.update(List.of(List.of(r(1000, 0)), List.of(r(1000, 20))), OptionalInt.of(0));
        assertEquals(1032, out.get(0).get(0).value(), 1e-9);
        assertEquals(984, out.get(1).get(0).value(), 1e-9);
    }

    @Test
    void drawBetweenEqualsChangesNothing() {
        var out = RatingMath.update(List.of(List.of(r(1000, 20), r(1000, 20)), List.of(r(1000, 20))), OptionalInt.empty());
        assertEquals(1000, out.get(0).get(1).value(), 1e-9);
        assertEquals(1000, out.get(1).get(0).value(), 1e-9);
    }

    @Test
    void upsetMovesMore() {
        var out = RatingMath.update(List.of(List.of(r(800, 20)), List.of(r(1200, 20))), OptionalInt.of(0));
        assertEquals(800 + 32 * (1 - 1 / (1 + Math.pow(10, 1))), out.get(0).get(0).value(), 1e-9);
    }

    @Test
    void onlyTwoTeams() {
        assertThrows(IllegalArgumentException.class, () -> RatingMath.update(
                List.of(List.of(r(1, 1)), List.of(r(1, 1)), List.of(r(1, 1))), OptionalInt.empty()));
    }
}
