package be.dbsdw.minigames.core.match;

import static org.junit.jupiter.api.Assertions.assertEquals;

import be.dbsdw.minigames.core.progress.XpRules;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PublicResultTest {
    private static final UUID A = new UUID(0, 1);
    private static final UUID B = new UUID(0, 2);
    private static final UUID C = new UUID(0, 3);

    @Test
    void leaverStaysRatedButIsNotPaid() {
        PublicResult r = PublicResult.of(List.of(List.of(A, B), List.of(C)), Set.of(A, C), OptionalInt.of(0));
        assertEquals(List.of(List.of(A, B), List.of(C)), r.teams());
        assertEquals(Map.of(A, XpRules.Result.WIN, C, XpRules.Result.LOSS), r.paid());
        assertEquals(3, r.players());
        assertEquals(List.of(C), r.opponents(A));
        assertEquals(List.of(A, B), r.opponents(C));
    }

    @Test
    void drawPaysEveryonePresentADraw() {
        PublicResult r = PublicResult.of(List.of(List.of(A), List.of(C)), Set.of(A, C), OptionalInt.empty());
        assertEquals(Map.of(A, XpRules.Result.DRAW, C, XpRules.Result.DRAW), r.paid());
    }
}
