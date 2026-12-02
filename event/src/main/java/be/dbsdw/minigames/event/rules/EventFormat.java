package be.dbsdw.minigames.event.rules;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** How times show up in texts. */
public final class EventFormat {
    private EventFormat() {}

    /** The wall clock time in the zone, e.g. {@code 14:00}. */
    public static String clock(Instant time, ZoneId zone) {
        return DateTimeFormatter.ofPattern("HH:mm").withZone(zone).format(time);
    }

    /** Minutes and seconds, e.g. {@code 12:40}; minutes go above 59 and a time that has passed shows {@code 0:00}. */
    public static String countdown(Duration left) {
        long seconds = Math.max(0, left.toSeconds() + (left.toNanosPart() > 0 ? 1 : 0));
        return seconds / 60 + ":" + String.format("%02d", seconds % 60);
    }
}
