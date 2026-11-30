package be.dbsdw.minigames.lang;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

/** The bytes of the {@code dbsdw:lang} transfer cookie: the language code in UTF-8. Clients can edit cookies, so decoding trusts nothing. */
public final class CookieCodec {
    private static final String AUTO = "auto";

    private CookieCodec() {
    }

    public static byte[] encode(Lang lang) {
        return lang.code().getBytes(StandardCharsets.UTF_8);
    }

    /** Written when the player went back to automatic detection, so the other server drops its saved choice too. */
    public static byte[] encodeAuto() {
        return AUTO.getBytes(StandardCharsets.UTF_8);
    }

    public static boolean isAuto(byte[] bytes) {
        return bytes != null && AUTO.equals(new String(bytes, StandardCharsets.UTF_8));
    }

    public static Optional<Lang> decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > 8) {
            return Optional.empty();
        }
        return Lang.parse(new String(bytes, StandardCharsets.UTF_8));
    }
}
