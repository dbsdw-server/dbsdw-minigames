package be.dbsdw.minigames.travel;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PayoutLinesTest {
    @Test
    void linesRoundTripAndGarbageIsSkipped() {
        List<PayoutLines.Line> lines = List.of(new PayoutLines.Line(7, new UUID(1, 2), "Steve_1", 150),
                new PayoutLines.Line(8, new UUID(3, 4), "alex", 17));
        String text = PayoutLines.encode(lines) + "garbage\n9\tnot-a-uuid\tx\t5\n";
        assertEquals(lines, PayoutLines.decode(text));
    }

    @Test
    void idsRoundTrip() {
        assertEquals(List.of(1L, 22L), PayoutLines.decodeIds(PayoutLines.encodeIds(List.of(1L, 22L)) + "x\n"));
        assertEquals(List.of(), PayoutLines.decodeIds(""));
    }
}
