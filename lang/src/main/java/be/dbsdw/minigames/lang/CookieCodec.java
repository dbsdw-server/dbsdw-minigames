package be.dbsdw.minigames.lang;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

/** The bytes of the {@code dbsdw:lang} transfer cookie: the language code in UTF-8. Clients can edit cookies, so decoding trusts nothing. */
public final class CookieCodec {
    private CookieCodec() {
    }

    public static byte[] encode(Lang lang) {
        return lang.code().getBytes(StandardCharsets.UTF_8);
    }

    public static Optional<Lang> decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > 8) {
            return Optional.empty();
        }
        return Lang.parse(new String(bytes, StandardCharsets.UTF_8));
    }
}
