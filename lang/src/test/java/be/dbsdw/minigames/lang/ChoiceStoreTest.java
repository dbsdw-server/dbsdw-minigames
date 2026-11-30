package be.dbsdw.minigames.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChoiceStoreTest {
    @TempDir
    Path dir;

    @Test
    void setGetClearSurviveANewInstance() {
        Path file = dir.resolve("choices.properties");
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        ChoiceStore store = new ChoiceStore(file);
        assertEquals(Optional.empty(), store.get(a));
        store.set(a, Lang.NL);
        store.set(b, Lang.EN);
        ChoiceStore reopened = new ChoiceStore(file);
        assertEquals(Optional.of(Lang.NL), reopened.get(a));
        assertEquals(Optional.of(Lang.EN), reopened.get(b));
        reopened.clear(a);
        assertEquals(Optional.empty(), new ChoiceStore(file).get(a));
        assertEquals(Optional.of(Lang.EN), new ChoiceStore(file).get(b));
    }

    @Test
    void aCorruptFileGivesNoChoicesAndDoesNotThrow() throws IOException {
        Path file = dir.resolve("choices.properties");
        Files.write(file, new byte[] {0, 1, 2, (byte) 0xff, '=', '\n', '\\', 'u', 'z'});
        ChoiceStore store = new ChoiceStore(file);
        assertEquals(Optional.empty(), store.get(UUID.randomUUID()));
        UUID a = UUID.randomUUID();
        store.set(a, Lang.NL);
        assertEquals(Optional.of(Lang.NL), new ChoiceStore(file).get(a));
    }

    @Test
    void unknownLanguageCodesInTheFileAreIgnored() throws IOException {
        UUID a = UUID.randomUUID();
        Path file = dir.resolve("choices.properties");
        Files.writeString(file, a + "=fr\nnot-a-uuid=nl\n");
        assertEquals(Optional.empty(), new ChoiceStore(file).get(a));
    }

    @Test
    void createsMissingParentDirectories() {
        Path file = dir.resolve("deep/er/choices.properties");
        UUID a = UUID.randomUUID();
        new ChoiceStore(file).set(a, Lang.EN);
        assertEquals(Optional.of(Lang.EN), new ChoiceStore(file).get(a));
    }
}
