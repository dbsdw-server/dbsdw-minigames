package be.dbsdw.minigames.bridge.gate;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** How times show up in the gate's texts. */
final class GateFormat {
    private GateFormat() {}

    /** The wall clock time in the zone, e.g. {@code 14:00}. */
    static String clock(Instant time, ZoneId zone) {
        return DateTimeFormatter.ofPattern("HH:mm").withZone(zone).format(time);
    }
}
