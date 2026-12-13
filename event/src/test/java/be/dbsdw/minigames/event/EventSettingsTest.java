package be.dbsdw.minigames.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class EventSettingsTest {
    /** This plugin's config.yml: other jars on the classpath (DiscordSRV) have one too, so pick the one with times. */
    private static YamlConfiguration bundled() throws IOException, InvalidConfigurationException {
        for (URL url : Collections.list(EventSettingsTest.class.getClassLoader().getResources("config.yml"))) {
            try (Reader in = new InputStreamReader(url.openStream(), StandardCharsets.UTF_8)) {
                YamlConfiguration yaml = new YamlConfiguration();
                yaml.load(in);
                if (yaml.isSet("times.zone")) {
                    return yaml;
                }
            }
        }
        throw new IllegalStateException("the event plugin's config.yml is not on the classpath");
    }

    @Test
    void theBundledConfigIsOffAndHoldsTheDecidedTimesAndNumbers() throws Exception {
        YamlConfiguration yaml = bundled();
        assertFalse(EventSettings.enabled(yaml), "off until the owner turns it on");
        EventSettings s = EventSettings.parse(yaml);
        assertEquals(Instant.parse("2026-12-15T12:00:00Z"), s.times().signup());
        assertEquals(Instant.parse("2026-12-15T13:00:00Z"), s.times().start());
        assertEquals(Instant.parse("2026-12-15T13:30:00Z"), s.times().deadline());
        assertEquals(Duration.ofMinutes(2), s.times().warning());
        assertEquals(Duration.ofMinutes(5), s.times().breakTime());
        assertEquals(16, s.times().needed());
        assertEquals(16, s.times().maxPerTeam());
        assertEquals(Duration.ofMinutes(15), s.times().lowerAfter());
        assertEquals(12, s.times().lowerNeeded());
        assertEquals(new EventMoney(1000, 400, 700), s.money());
        assertEquals(Instant.parse("2026-12-15T14:00:00Z"), s.latestOpening());
    }

    @Test
    void theLatestOpeningDefaultsToHalfAnHourAfterTheDeadlineAndIsNeverBeforeIt() throws Exception {
        YamlConfiguration yaml = bundled();
        yaml.set("times.latest-opening", null);
        assertEquals(Instant.parse("2026-12-15T14:00:00Z"), EventSettings.parse(yaml).latestOpening());
        yaml.set("times.latest-opening", "2026-12-15 14:10");
        assertThrows(IllegalArgumentException.class, () -> EventSettings.parse(yaml));
    }

    @Test
    void timesInOtherOrderOrNotInQuotesAreRefusedWithAReason() throws Exception {
        YamlConfiguration yaml = bundled();
        yaml.set("times.start", "2026-12-15 12:00");
        yaml.set("times.signup", "2026-12-15 13:00");
        assertTrue(assertThrows(IllegalArgumentException.class, () -> EventSettings.parse(yaml))
                .getMessage().contains("order"));
        YamlConfiguration bad = bundled();
        bad.set("times.start", "tomorrow");
        assertTrue(assertThrows(IllegalArgumentException.class, () -> EventSettings.parse(bad))
                .getMessage().contains("times.start"));
        YamlConfiguration zone = bundled();
        zone.set("times.zone", "Mars/Olympus");
        assertThrows(IllegalArgumentException.class, () -> EventSettings.parse(zone));
    }

    @Test
    void wrongNumbersAreRefused() throws Exception {
        for (String[] change : new String[][] {{"needed", "1"}, {"max-per-team", "0"}, {"warning-minutes", "0"},
                {"break-minutes", "-1"}}) {
            YamlConfiguration yaml = bundled();
            yaml.set(change[0], Double.parseDouble(change[1]));
            assertThrows(IllegalArgumentException.class, () -> EventSettings.parse(yaml), change[0]);
        }
        YamlConfiguration money = bundled();
        money.set("money.win", null);
        assertThrows(IllegalArgumentException.class, () -> EventSettings.parse(money));
        YamlConfiguration negative = bundled();
        negative.set("money.loss", -5);
        assertThrows(IllegalArgumentException.class, () -> EventSettings.parse(negative));
    }

    @Test
    void theBundledConfigHasTheWarmupVoteAndManualStart() throws Exception {
        EventSettings s = EventSettings.parse(bundled());
        assertEquals("maanwoud", s.warmupArena());
        assertEquals(Duration.ofMinutes(15), s.flow().warmupLead());
        assertEquals(Duration.ofSeconds(40), s.flow().voteLead());
        assertEquals(Duration.ofSeconds(30), s.flow().voteLength());
        assertEquals(Duration.ofSeconds(60), s.manualDelay());
    }
}
