package be.dbsdw.minigames.lang;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class CookieCodecTest {
    @Test
    void roundTrip() {
        for (Lang lang : Lang.values()) {
            assertEquals(Optional.of(lang), CookieCodec.decode(CookieCodec.encode(lang)));
        }
        assertArrayEquals("nl".getBytes(StandardCharsets.UTF_8), CookieCodec.encode(Lang.NL));
    }

    @Test
    void autoMeansNoChoice() {
        assertEquals(Optional.empty(), CookieCodec.decode(CookieCodec.encodeAuto()));
        assertEquals(true, CookieCodec.isAuto(CookieCodec.encodeAuto()));
        assertEquals(false, CookieCodec.isAuto(CookieCodec.encode(Lang.NL)));
        assertEquals(false, CookieCodec.isAuto(null));
        assertEquals(false, CookieCodec.isAuto(new byte[0]));
    }

    @Test
    void garbageDecodesToEmpty() {
        assertEquals(Optional.empty(), CookieCodec.decode(null));
        assertEquals(Optional.empty(), CookieCodec.decode(new byte[0]));
        assertEquals(Optional.empty(), CookieCodec.decode("fr".getBytes(StandardCharsets.UTF_8)));
        assertEquals(Optional.empty(), CookieCodec.decode(new byte[1024 * 1024]));
        assertEquals(Optional.empty(), CookieCodec.decode(new byte[] {(byte) 0xff, (byte) 0xfe}));
    }
}
