package be.dbsdw.minigames.paintball;

import static org.junit.jupiter.api.Assertions.assertEquals;

import be.dbsdw.minigames.paintball.rules.ShopItem;
import org.junit.jupiter.api.Test;

class ShopLayoutTest {
    @Test
    void slotsHaveNoGapsInEitherMode() {
        assertEquals(11, ShopLayout.slot(ShopItem.DEFUSE_KIT, true));
        assertEquals(11, ShopLayout.slot(ShopItem.REPAIR, false));
        assertEquals(-1, ShopLayout.slot(ShopItem.REPAIR, true));
        assertEquals(-1, ShopLayout.slot(ShopItem.DEFUSE_KIT, false));
        assertEquals(16, ShopLayout.slot(ShopItem.PAINT_GRENADE, true));
    }

    @Test
    void widthsAndShifts() {
        assertEquals(23, ShopLayout.textWidth("1100"));
        assertEquals(17, ShopLayout.textWidth("650"));
        assertEquals(15, ShopLayout.tinyWidth("1100"));
        assertEquals(33, ShopLayout.tinyWidth("GRANATEN"));
        assertEquals(7, ShopLayout.tinyWidth(ShopLayout.TICK));
        assertEquals(-37, ShopLayout.shiftWidth(ShopLayout.shift(-37)));
        assertEquals(100, ShopLayout.shiftWidth(ShopLayout.shift(100)));
        assertEquals(0, ShopLayout.shiftWidth(ShopLayout.shift(0)));
        assertEquals(1000, ShopLayout.shiftWidth(ShopLayout.shift(1000)));
    }
}
