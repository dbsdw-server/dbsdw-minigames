package be.dbsdw.minigames.bridge.gate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.UUID;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class HoldConfigTest {
    /** This plugin's config.yml: other jars on the classpath have one too, so pick the one with an event block. */
    private static YamlConfiguration bundled() throws IOException, InvalidConfigurationException {
        for (URL url : Collections.list(HoldConfigTest.class.getClassLoader().getResources("config.yml"))) {
            try (Reader in = new InputStreamReader(url.openStream(), StandardCharsets.UTF_8)) {
                YamlConfiguration yaml = new YamlConfiguration();
                yaml.load(in);
                if (yaml.isConfigurationSection("event")) {
                    return yaml;
                }
            }
        }
        throw new IllegalStateException("the bridge's config.yml is not on the classpath");
    }

    // HoldArea

    @Test
    void aBoxHoldsEveryBlockBetweenItsCornersInItsWorldOnly() {
        HoldArea box = HoldArea.box("world", 10, 60, 10, -10, 80, -10);
        assertTrue(box.contains("world", 0.5, 64, 0.5, 999, 999));
        assertTrue(box.contains("world", 10.9, 80.9, 10.9, 0, 0), "the last block of the box");
        assertFalse(box.contains("world", 11, 64, 0, 0, 0));
        assertFalse(box.contains("world", 0, 59.9, 0, 0, 0));
        assertFalse(box.contains("world_nether", 0, 64, 0, 0, 0));
    }

    @Test
    void withoutABoxTwentyBlocksAroundTheSpawnHoldPlayers() {
        HoldArea around = HoldArea.aroundSpawn();
        assertTrue(around.contains("any", 120, 5, 80, 100, 80));
        assertTrue(around.contains("any", 100, 200, 100, 100, 100), "height does not matter");
        assertFalse(around.contains("any", 115, 5, 115, 100, 100), "21 across the diagonal is too far");
        assertFalse(around.contains("any", 121, 5, 80, 100, 80));
        assertFalse(around.isBox());
    }

    @Test
    void aMissingOrUnknownWorldGivesTheFallbackWithTheReason() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        HoldArea.Parsed none = HoldArea.parse(null, w -> true);
        assertNotNull(none.problem());
        assertFalse(none.area().isBox());
        yaml.set("world", "survival");
        yaml.set("min.x", 0);
        yaml.set("min.y", 0);
        yaml.set("min.z", 0);
        yaml.set("max.x", 5);
        yaml.set("max.y", 5);
        yaml.set("max.z", 5);
        HoldArea.Parsed unknown = HoldArea.parse(yaml, w -> false);
        assertTrue(unknown.problem().contains("survival"));
        assertFalse(unknown.area().isBox());
        HoldArea.Parsed ok = HoldArea.parse(yaml, w -> true);
        assertNull(ok.problem());
        assertTrue(ok.area().isBox());
        yaml.set("max.z", null);
        assertTrue(HoldArea.parse(yaml, w -> true).problem().contains("max.z"));
    }

    // StaffList

    @Test
    void staffAreMatchedByNameWithoutCaseOrByUuid() {
        UUID id = UUID.fromString("11111111-2222-3333-4444-555555555555");
        StaffList staff = new StaffList(java.util.List.of("Alice", " ", id.toString()));
        assertTrue(staff.matches(new UUID(0, 1), "alice"));
        assertTrue(staff.matches(id, "Somebody"));
        assertFalse(staff.matches(new UUID(0, 2), "bob"));
    }

    // CombatBook

    @Test
    void damageInTheLastTenSecondsIsCombat() {
        CombatBook book = new CombatBook();
        UUID id = new UUID(0, 1);
        Instant t = Instant.parse("2026-12-15T14:00:00Z");
        assertFalse(book.inCombat(id, t));
        book.hit(id, t);
        assertTrue(book.inCombat(id, t.plusMillis(9999)));
        assertFalse(book.inCombat(id, t.plusSeconds(10)));
        book.hit(id, t.plusSeconds(20));
        book.forget(id);
        assertFalse(book.inCombat(id, t.plusSeconds(21)));
    }

    // GateConfig

    @Test
    void theBundledConfigIsOffAndHoldsTheDecidedTimes() throws Exception {
        YamlConfiguration yaml = bundled();
        assertFalse(GateConfig.enabled(yaml.getConfigurationSection("event")), "off until the owner turns it on");
        GateConfig config = GateConfig.parse(yaml.getConfigurationSection("event"), "");
        assertEquals(Instant.parse("2026-12-15T12:00:00Z"), config.opensAt());
        assertEquals(Instant.parse("2026-12-15T14:00:00Z"), config.latestOpening());
        assertEquals(java.util.List.of(), config.openCommands());
        assertNull(config.url());
    }

    @Test
    void anAbsentBlockIsOffAndTheUrlFallsBackToThePayoutsAddress() throws Exception {
        assertFalse(GateConfig.enabled(null));
        YamlConfiguration yaml = bundled();
        yaml.set("event.url", "");
        GateConfig config = GateConfig.parse(yaml.getConfigurationSection("event"), "http://1.2.3.4:25600/");
        assertEquals("http://1.2.3.4:25600", config.url().toString());
        yaml.set("event.url", "http://5.6.7.8:25600");
        assertEquals("http://5.6.7.8:25600",
                GateConfig.parse(yaml.getConfigurationSection("event"), "http://1.2.3.4:25600").url().toString());
    }

    @Test
    void badTimesOrAddressesAreRefusedWithAReason() throws Exception {
        YamlConfiguration a = bundled();
        a.set("event.opens-at", "soon");
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> GateConfig.parse(a.getConfigurationSection("event"), "")).getMessage().contains("opens-at"));
        YamlConfiguration b = bundled();
        b.set("event.latest-opening", "2026-12-15 11:00");
        assertThrows(IllegalArgumentException.class, () -> GateConfig.parse(b.getConfigurationSection("event"), ""));
        YamlConfiguration c = bundled();
        c.set("event.url", "ftp://x");
        assertThrows(IllegalArgumentException.class, () -> GateConfig.parse(c.getConfigurationSection("event"), ""));
        YamlConfiguration d = bundled();
        d.set("event.zone", "Mars/Base");
        assertThrows(IllegalArgumentException.class, () -> GateConfig.parse(d.getConfigurationSection("event"), ""));
        YamlConfiguration e = bundled();
        e.set("event.opens-at", null);
        assertThrows(IllegalArgumentException.class, () -> GateConfig.parse(e.getConfigurationSection("event"), ""));
    }
}
