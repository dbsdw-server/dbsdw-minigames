package be.dbsdw.minigames.paintball.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class PowerupSettingsTest {
    private final PowerupSettings settings = PowerupSettings.defaults();

    @Test
    void activeFollowsThePlayersPerEightRoundedDown() {
        assertEquals(3, settings.activeFor(6));
        assertEquals(6, settings.activeFor(16));
        assertEquals(9, settings.activeFor(24));
    }

    @Test
    void neverBelowMaxActiveAndAtMostTen() {
        assertEquals(3, settings.activeFor(0));
        assertEquals(3, settings.activeFor(1));
        assertEquals(10, settings.activeFor(30), "3 * 30 / 8 is 11, capped to 10 (dividing first would give 9)");
        assertEquals(10, settings.activeFor(500));
    }

    @Test
    void aMaxActiveAboveTenIsKept() {
        PowerupSettings many = new PowerupSettings(List.of(PowerupType.SHIELD), 600, 200, 160, 200, 4.0, 12, 1.0);
        assertEquals(12, many.activeFor(30));
    }
}
