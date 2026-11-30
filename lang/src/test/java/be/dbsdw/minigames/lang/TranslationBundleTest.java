package be.dbsdw.minigames.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.translation.GlobalTranslator;
import net.kyori.adventure.translation.Translator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TranslationBundleTest {
    private Translator source;

    @BeforeEach
    void register() {
        TextBook book = new TextBook(Map.of(
                Lang.EN, Map.of("hello", "<red>Hello <name></red>", "only-en", "English only", "game", "Paintball"),
                Lang.NL, Map.of("hello", "<red>Hallo <name></red>", "only-nl", "Alleen Nederlands", "game", "Verfbom")),
                key -> { });
        source = TranslationBundle.build(Key.key("dbsdw", "test"), "t.", book);
        GlobalTranslator.translator().addSource(source);
    }

    @AfterEach
    void unregister() {
        GlobalTranslator.translator().removeSource(source);
    }

    private static String render(Component c, String tag) {
        return PlainTextComponentSerializer.plainText().serialize(GlobalTranslator.render(c, Locale.forLanguageTag(tag)));
    }

    @Test
    void rendersPerLanguageWithPlaceholders() {
        Component c = Component.translatable("t.hello", Component.text("x"));
        Component withArg = Component.translatable("t.hello", net.kyori.adventure.text.minimessage.translation.Argument.tagResolver(
                Placeholder.unparsed("name", "Bob")));
        assertEquals("Hello Bob", render(withArg, "en-US"));
        assertEquals("Hallo Bob", render(withArg, "nl-BE"));
        assertEquals("Hello Bob", render(withArg, "de-DE"), "any other language gets English");
        assertTrue(render(c, "en").startsWith("Hello"));
    }

    @Test
    void missingKeysFallBackToTheOtherLanguage() {
        assertEquals("English only", render(Component.translatable("t.only-en"), "nl"));
        assertEquals("Alleen Nederlands", render(Component.translatable("t.only-nl"), "en"));
    }

    @Test
    void unknownKeyStaysUntranslatedWithItsFallback() {
        assertEquals("fallback", render(Component.translatable("t.nope", "fallback"), "nl"));
    }

    @Test
    void nestedTranslatablesInsidePlaceholdersAreTranslatedToo() {
        Component game = Component.translatable("t.game");
        Component c = Component.translatable("t.hello", net.kyori.adventure.text.minimessage.translation.Argument.tagResolver(
                Placeholder.component("name", game)));
        assertEquals("Hello Paintball", render(c, "en"));
        assertEquals("Hallo Verfbom", render(c, "nl"));
    }

    @Test
    void keysAreListed() {
        assertEquals(List.of("game", "hello", "only-en", "only-nl"),
                TranslationBundle.keys(new TextBook(Map.of(Lang.EN, Map.of("hello", "a", "game", "b", "only-en", "c"),
                        Lang.NL, Map.of("only-nl", "d")), k -> { })).stream().sorted().toList());
    }
}
