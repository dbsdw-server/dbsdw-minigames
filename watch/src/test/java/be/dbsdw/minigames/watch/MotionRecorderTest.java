package be.dbsdw.minigames.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.gson.JsonArray;
import org.junit.jupiter.api.Test;

class MotionRecorderTest {
    @Test
    void ringKeepsTheNewestOldestFirst() {
        MotionRecorder r = new MotionRecorder(3);
        for (int i = 0; i < 5; i++) {
            if (i == 4) {
                r.swing();
                r.attack(1, 0, 2);
                r.setback();
            }
            r.sample(i, i, 64, 0, 90, 0, 0.1, 0, 0, true);
        }
        JsonArray rows = r.toJson();
        assertEquals(3, rows.size());
        assertEquals(2, rows.get(0).getAsJsonArray().get(0).getAsLong());
        JsonArray last = rows.get(2).getAsJsonArray();
        assertEquals(MotionRecorder.WIDTH, last.size());
        assertEquals(1, last.get(10).getAsInt());
        assertEquals(1, last.get(11).getAsInt());
        assertEquals(2.0, last.get(14).getAsDouble());
        assertEquals(1, last.get(15).getAsInt());
        assertEquals(0, rows.get(1).getAsJsonArray().get(10).getAsInt(), "swing marks one sample only");
    }
}
