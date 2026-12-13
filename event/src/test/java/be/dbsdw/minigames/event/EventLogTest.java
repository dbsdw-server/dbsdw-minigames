package be.dbsdw.minigames.event;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EventLogTest {
    @Test
    void lineHasTimeTickTypeAndEscapedFields() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("shooter", "Ann \"A\"");
        fields.put("team", 1);
        fields.put("bot", false);
        assertEquals("{\"t\":1000,\"time\":\"1970-01-01T00:00:01Z\",\"tick\":40,\"type\":\"out\","
                + "\"shooter\":\"Ann \\\"A\\\"\",\"team\":1,\"bot\":false}", EventLog.line(1000, 40, "out", fields));
    }
}
