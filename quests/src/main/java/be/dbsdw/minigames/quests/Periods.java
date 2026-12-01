package be.dbsdw.minigames.quests;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalAdjusters;

/** Daily and weekly periods in the server's time zone: their ids and when they end. */
final class Periods {
    private Periods() {}

    /** {@code 2026-12-01} for a day, {@code 2026-W49} for an ISO week (weeks start on Monday). */
    static String id(Quest.Pool pool, ZonedDateTime now) {
        return switch (pool) {
            case DAILY -> now.toLocalDate().toString();
            case WEEKLY -> now.get(IsoFields.WEEK_BASED_YEAR) + "-W" + String.format("%02d", now.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
            case STORY -> "";
        };
    }

    /** Time left until the period of {@code now} ends. */
    static Duration left(Quest.Pool pool, ZonedDateTime now) {
        ZoneId zone = now.getZone();
        LocalDate next = switch (pool) {
            case DAILY -> now.toLocalDate().plusDays(1);
            case WEEKLY -> now.toLocalDate().with(TemporalAdjusters.next(DayOfWeek.MONDAY));
            case STORY -> now.toLocalDate().plusYears(100);
        };
        return Duration.between(now, next.atStartOfDay(zone));
    }

    /** "5h 12m" / "2d 4h" / "8m". */
    static String format(Duration left) {
        long minutes = Math.max(0, left.toMinutes());
        long days = minutes / (60 * 24);
        long hours = minutes / 60 % 24;
        long mins = minutes % 60;
        if (days > 0) {
            return days + "d " + hours + "h";
        }
        return hours > 0 ? hours + "h " + mins + "m" : mins + "m";
    }
}
