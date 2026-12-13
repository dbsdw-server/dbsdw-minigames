package be.dbsdw.minigames.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

class AnswerTest {
    @Test
    void parsesAndNormalises() {
        Answer a = Answer.parse(JsonParser.parseString("""
                {"verdict": {"false_alarm": 2, "real_cheat": 1, "unsure": 1},
                 "next_check": {"rest": 0.1, "alert": 0.7, "close": 0.2, "bogus": 1}, "model": "m"}
                """).getAsJsonObject());
        assertEquals(0.5, a.falseAlarm(), 1e-9);
        assertEquals(0.25, a.realCheat(), 1e-9);
        assertEquals(Answer.Verdict.FALSE_ALARM, a.verdict());
        assertEquals(WatchLevel.ALERT, a.nextLevel(WatchLevel.NORMAL));
        assertEquals("m", a.model());
    }

    @Test
    void missingNextCheckKeepsFallback() {
        Answer a = Answer.parse(JsonParser.parseString("""
                {"verdict": {"false_alarm": 0.1, "real_cheat": 0.2, "unsure": 0.7}}
                """).getAsJsonObject());
        assertEquals(Answer.Verdict.UNSURE, a.verdict());
        assertEquals(WatchLevel.CLOSE, a.nextLevel(WatchLevel.CLOSE));
    }

    @Test
    void rejectsGarbage() {
        assertThrows(IllegalArgumentException.class, () -> Answer.parse(JsonParser.parseString("{}")
                .getAsJsonObject()));
        assertThrows(IllegalArgumentException.class, () -> Answer.parse(JsonParser.parseString(
                "{\"verdict\": {\"false_alarm\": 0, \"real_cheat\": 0, \"unsure\": 0}}").getAsJsonObject()));
        assertThrows(IllegalArgumentException.class, () -> Answer.parse(JsonParser.parseString(
                "{\"verdict\": {\"false_alarm\": -1, \"real_cheat\": 2, \"unsure\": 0}}").getAsJsonObject()));
    }
}
