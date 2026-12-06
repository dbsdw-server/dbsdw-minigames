package be.dbsdw.minigames.event;

import be.dbsdw.minigames.event.rules.EventTimes;
import be.dbsdw.minigames.event.rules.FlowPlan;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import org.bukkit.configuration.ConfigurationSection;

/**
 * The event's numbers and times from {@code config.yml}.
 *
 * @param latestOpening survival opens at this moment at the latest, also when no match has ended; the bridge on
 *                      survival has the same time, so players on both servers are free at once
 * @param flow          when the warm-up and the vote happen
 * @param warmupArena   the arena of the warm-up (the event's Maanwoud)
 * @param manualDelay   a staff start ({@code /event start}) waits this long, so players can still leave the queue
 */
public record EventSettings(ZoneId zone, EventTimes times, EventMoney money, Instant latestOpening, FlowPlan flow,
                            String warmupArena, Duration manualDelay) {
    /** Without {@code times.latest-opening}: this long after the deadline. */
    private static final Duration DEFAULT_LATEST = Duration.ofMinutes(30);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm[:ss]");

    /** Whether the event is on. Everything else is only read when it is. */
    public static boolean enabled(ConfigurationSection config) {
        return config.getBoolean("enabled", false);
    }

    /** @throws IllegalArgumentException with a readable reason when a value is missing or wrong */
    public static EventSettings parse(ConfigurationSection config) {
        ZoneId zone;
        try {
            zone = ZoneId.of(text(config, "times.zone"));
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("times.zone: " + e.getMessage(), e);
        }
        Instant signup = time(config, "times.signup", zone);
        Instant start = time(config, "times.start", zone);
        Instant deadline = time(config, "times.deadline", zone);
        Instant latest = config.isSet("times.latest-opening") ? time(config, "times.latest-opening", zone)
                : deadline.plus(DEFAULT_LATEST);
        if (latest.isBefore(deadline)) {
            throw new IllegalArgumentException("times.latest-opening must not be before the deadline");
        }
        int needed = config.getInt("needed", 16);
        int maxPerTeam = config.getInt("max-per-team", 16);
        Duration warning = minutes(config, "warning-minutes");
        Duration breakTime = minutes(config, "break-minutes");
        Duration lowerAfter = minutes(config, "lower-after-minutes");
        // Never above needed, so a test config with a small needed still works.
        int lowerNeeded = Math.min(needed, config.getInt("lower-needed", needed));
        EventMoney money;
        EventTimes times;
        try {
            times = new EventTimes(signup, start, deadline, warning, breakTime, needed, maxPerTeam,
                    lowerAfter, lowerNeeded);
            money = new EventMoney(amount(config, "money.win"), amount(config, "money.loss"),
                    amount(config, "money.draw"));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
        FlowPlan flow;
        try {
            flow = new FlowPlan(Duration.ofSeconds(Math.round(config.getDouble("warmup.minutes-before", 15) * 60)),
                    Duration.ofSeconds(config.getInt("vote.seconds-before", 40)),
                    Duration.ofSeconds(config.getInt("vote.seconds", 30)));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("warmup/vote: " + e.getMessage(), e);
        }
        String warmupArena = config.getString("warmup.arena", "maanwoud").strip();
        int manual = config.getInt("manual-start-seconds", 60);
        if (manual < 0) {
            throw new IllegalArgumentException("manual-start-seconds must be 0 or more");
        }
        return new EventSettings(zone, times, money, latest, flow, warmupArena, Duration.ofSeconds(manual));
    }

    private static String text(ConfigurationSection config, String path) {
        String value = config.getString(path);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(path + " is missing");
        }
        return value.strip();
    }

    private static Instant time(ConfigurationSection config, String path, ZoneId zone) {
        String value = text(config, path);
        try {
            return LocalDateTime.parse(value, TIME).atZone(zone).toInstant();
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(path + ": \"" + value
                    + "\" is not a time like \"2026-12-15 14:00\" (write it in quotes)", e);
        }
    }

    private static long amount(ConfigurationSection config, String path) {
        if (!config.isSet(path)) {
            throw new IllegalArgumentException(path + " is missing");
        }
        return config.getLong(path);
    }

    private static Duration minutes(ConfigurationSection config, String path) {
        double value = config.getDouble(path, Double.NaN);
        if (Double.isNaN(value) || value <= 0) {
            throw new IllegalArgumentException(path + " must be above 0");
        }
        return Duration.ofMillis(Math.round(value * 60_000));
    }
}
