package be.dbsdw.minigames.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.InetAddress;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LanguageServiceTest {
    @TempDir
    Path dir;

    private final UUID id = UUID.randomUUID();

    private LanguageService service(String country) {
        GeoCountry geo = address -> Optional.ofNullable(country);
        return new LanguageService(new ChoiceStore(dir.resolve("c.properties")), () -> geo);
    }

    private static InetAddress ip() throws Exception {
        return InetAddress.getByName("8.8.8.8");
    }

    @Test
    void unknownPlayerIsEnglish() {
        assertEquals(Lang.EN, service(null).of(id));
    }

    @Test
    void dutchClientJoinsInDutch() throws Exception {
        LanguageService s = service(null);
        s.detect(id, "nl_nl", ip());
        assertEquals(Lang.NL, s.of(id));
    }

    @Test
    void dutchIpEnglishClientJoinsInDutch() throws Exception {
        LanguageService s = service("NL");
        s.detect(id, "en_us", ip());
        assertEquals(Lang.NL, s.of(id));
    }

    @Test
    void savedChoiceWinsAndClearReturnsToDetection() throws Exception {
        LanguageService s = service("NL");
        s.detect(id, "nl_be", ip());
        s.choose(id, Lang.EN);
        assertEquals(Lang.EN, s.of(id));
        s.detect(id, "nl_be", ip());
        assertEquals(Lang.EN, s.of(id), "a rejoin keeps the choice");
        s.clearChoice(id, "nl_be", ip());
        assertEquals(Lang.NL, s.of(id));
    }

    @Test
    void choiceSurvivesARestart() throws Exception {
        service(null).choose(id, Lang.NL);
        LanguageService again = service(null);
        assertEquals(Lang.NL, again.of(id), "an offline player still has the saved choice");
        again.detect(id, "en_us", ip());
        assertEquals(Lang.NL, again.of(id));
    }

    @Test
    void localeChangeRecomputes() throws Exception {
        LanguageService s = service(null);
        s.detect(id, "en_us", ip());
        assertEquals(Lang.EN, s.of(id));
        s.detect(id, "nl_nl", ip());
        assertEquals(Lang.NL, s.of(id));
    }

    @Test
    void missingAddressAndGeoFailureFallBackToTheClient() {
        LanguageService s = service("NL");
        s.detect(id, "de_de", null);
        assertEquals(Lang.EN, s.of(id));
        LanguageService broken = new LanguageService(new ChoiceStore(dir.resolve("d.properties")), () -> a -> {
            throw new IllegalStateException("db closed");
        });
        broken.detect(id, "nl_nl", null);
        assertEquals(Lang.NL, broken.of(id));
    }

    @Test
    void quitForgetsTheCacheButNotTheChoice() throws Exception {
        LanguageService s = service("NL");
        s.detect(id, "en_us", ip());
        s.choose(id, Lang.EN);
        s.forget(id);
        assertEquals(Lang.EN, s.of(id));
        UUID other = UUID.randomUUID();
        s.detect(other, "en_us", ip());
        s.forget(other);
        assertEquals(Lang.EN, s.of(other), "an offline player without a choice is English");
    }

    @Test
    void preLoginUsesTheChoiceThenTheCountryAndCachesNothing() throws Exception {
        LanguageService s = service("BE");
        assertEquals(Lang.NL, s.preLogin(id, ip()));
        assertEquals(Lang.EN, s.of(id), "nothing cached");
        s.choose(id, Lang.EN);
        assertEquals(Lang.EN, s.preLogin(id, ip()));
        assertEquals(Lang.EN, service(null).preLogin(UUID.randomUUID(), null));
    }

    @Test
    void theApplierSeesEveryChange() throws Exception {
        LanguageService s = service("NL");
        java.util.List<String> seen = new java.util.ArrayList<>();
        s.onChange((who, lang) -> seen.add(who.equals(id) ? lang.code() : "other"));
        s.detect(id, "en_us", ip());
        s.choose(id, Lang.EN);
        s.reapply(id);
        s.reapply(UUID.randomUUID());
        assertEquals(java.util.List.of("nl", "en", "en"), seen);
    }

    @Test
    void theTransferCookieSetsAndClearsTheChoice() throws Exception {
        LanguageService s = service(null);
        s.applyCookie(id, CookieCodec.encode(Lang.NL));
        assertEquals(Lang.NL, s.preLogin(id, ip()));
        s.applyCookie(id, new byte[] {1, 2, 3});
        s.applyCookie(id, null);
        assertEquals(Optional.of(Lang.NL), s.choice(id), "garbage changes nothing");
        s.applyCookie(id, CookieCodec.encodeAuto());
        assertEquals(Optional.empty(), s.choice(id));
    }

    @Test
    void fixedServiceAlwaysAnswersTheSame() {
        assertEquals(Lang.NL, LanguageService.fixed(Lang.NL).of(id));
        assertEquals(Lang.NL, LanguageService.fixed(Lang.NL).preLogin(id, null));
    }
}
