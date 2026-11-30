package be.dbsdw.minigames.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class LanguageDetectorTest {
    private static Lang detect(Lang saved, String locale, String country) {
        return LanguageDetector.detect(Optional.ofNullable(saved), locale, Optional.ofNullable(country));
    }

    @Test
    void savedChoiceBeatsEverything() {
        assertEquals(Lang.EN, detect(Lang.EN, "nl_nl", "NL"));
        assertEquals(Lang.NL, detect(Lang.NL, "en_us", "US"));
    }

    @Test
    void dutchClientAnywhere() {
        assertEquals(Lang.NL, detect(null, "nl_be", "US"));
        assertEquals(Lang.NL, detect(null, "nl_nl", null));
        assertEquals(Lang.NL, detect(null, "nl-BE", null));
    }

    @Test
    void englishClientDutchIp() {
        assertEquals(Lang.NL, detect(null, "en_us", "NL"));
    }

    @Test
    void belgianFrenchClientBelgianIp() {
        assertEquals(Lang.NL, detect(null, "fr_be", "BE"));
    }

    @Test
    void nothingKnownIsEnglish() {
        assertEquals(Lang.EN, detect(null, "", null));
        assertEquals(Lang.EN, detect(null, null, null));
    }

    @Test
    void foreignIsEnglish() {
        assertEquals(Lang.EN, detect(null, "de_de", "DE"));
        assertEquals(Lang.EN, detect(null, "en_us", "FR"));
    }

    @Test
    void countryIsCaseInsensitive() {
        assertEquals(Lang.NL, detect(null, "", "nl"));
        assertEquals(Lang.NL, detect(null, "", "Be"));
    }

    @Test
    void parseAcceptsEnNlAnyCase() {
        assertEquals(Optional.of(Lang.EN), Lang.parse("en"));
        assertEquals(Optional.of(Lang.NL), Lang.parse("NL"));
        assertEquals(Optional.of(Lang.NL), Lang.parse(" nl "));
    }

    @Test
    void parseRejectsOther() {
        assertEquals(Optional.empty(), Lang.parse("fr"));
        assertEquals(Optional.empty(), Lang.parse(""));
        assertEquals(Optional.empty(), Lang.parse(null));
        assertEquals("nl", Lang.NL.code());
    }
}
