package be.dbsdw.minigames.bridge.gate;

import java.net.URI;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.bukkit.configuration.ConfigurationSection;

/**
 * The {@code event:} block of the bridge's config. An existing config.yml is never rewritten: every key has its
 * default here, in code.
 *
 * @param url      the minigame server's base address (no path), or null when none is given: then there is no status
 *                 and survival opens at {@code latestOpening}
 * @param staff    names and UUIDs allowed in while CLOSED
 * @param spawnBox the {@code spawn-box} section, or null
 */
public record GateConfig(ZoneId zone, Instant opensAt, Instant latestOpening, URI url, List<String> openCommands,
                         StaffList staff, ConfigurationSection spawnBox) {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm[:ss]");

    /** Whether the event is on. Nothing else is read when it is not. */
    public static boolean enabled(ConfigurationSection event) {
        return event != null && event.getBoolean("enabled", false);
    }

    /**
     * @param event       the {@code event:} section
     * @param fallbackUrl used when {@code event.url} is empty (the payouts address: the same minigame server)
     * @throws IllegalArgumentException with the reason when the times or the address are invalid
     */
    public static GateConfig parse(ConfigurationSection event, String fallbackUrl) {
        ZoneId zone;
        try {
            zone = ZoneId.of(event.getString("zone", "Europe/Brussels").strip());
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("event.zone: " + e.getMessage(), e);
        }
        Instant opens = time(event, "opens-at", zone);
        Instant latest = time(event, "latest-opening", zone);
        if (latest.isBefore(opens)) {
            throw new IllegalArgumentException("event.latest-opening is before event.opens-at");
        }
        String address = event.getString("url", "");
        if (address == null || address.isBlank()) {
            address = fallbackUrl == null ? "" : fallbackUrl;
        }
        URI url = null;
        if (!address.isBlank()) {
            try {
                url = URI.create(address.strip().replaceAll("/+$", ""));
                if (!"http".equals(url.getScheme()) && !"https".equals(url.getScheme())) {
                    throw new IllegalArgumentException("not http(s)");
                }
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("event.url \"" + address + "\": " + e.getMessage(), e);
            }
        }
        return new GateConfig(zone, opens, latest, url, List.copyOf(event.getStringList("open-commands")),
                new StaffList(event.getStringList("staff")), event.getConfigurationSection("spawn-box"));
    }

    private static Instant time(ConfigurationSection event, String key, ZoneId zone) {
        String value = event.getString(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("event." + key + " is missing");
        }
        try {
            return LocalDateTime.parse(value.strip(), TIME).atZone(zone).toInstant();
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("event." + key + ": \"" + value
                    + "\" is not a time like \"2026-12-15 13:00\" (write it in quotes)", e);
        }
    }
}
