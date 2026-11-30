package be.dbsdw.minigames.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MessageParityTest {
    @Test
    void equalFilesHaveNoProblems() {
        Map<String, String> en = Map.of("version", "1", "a", "<red>Hi <player></red>", "b", "<queued>/<needed>");
        Map<String, String> nl = Map.of("version", "4", "a", "<green>Hoi <player></green>", "b", "<needed> van <queued>");
        assertEquals(List.of(), MessageParity.problems(en, nl));
    }

    @Test
    void keysInOnlyOneFileAreReported() {
        List<String> p = MessageParity.problems(Map.of("a", "x", "only-en", "y"), Map.of("a", "x", "only-nl", "z"));
        assertEquals(2, p.size());
        assertTrue(p.stream().anyMatch(s -> s.contains("only-en") && s.contains("missing in nl")), p.toString());
        assertTrue(p.stream().anyMatch(s -> s.contains("only-nl") && s.contains("missing in en")), p.toString());
    }

    @Test
    void differentPlaceholdersAreReported() {
        List<String> p = MessageParity.problems(Map.of("a", "<count> players"), Map.of("a", "<aantal> spelers"));
        assertEquals(1, p.size());
        assertTrue(p.get(0).contains("a") && p.get(0).contains("count") && p.get(0).contains("aantal"), p.toString());
    }

    @Test
    void repeatedPlaceholdersCountAsDifferent() {
        assertEquals(1, MessageParity.problems(Map.of("a", "<n> and <n>"), Map.of("a", "<n>")).size());
    }

    @Test
    void formattingTagsAreNotPlaceholders() {
        Map<String, String> en = Map.of("a", "<#D9C78F><bold>Go</bold></#D9C78F><newline><font:dbsdw:menu>x</font><click:run_command:'/q'>y</click>");
        Map<String, String> nl = Map.of("a", "plain");
        assertEquals(List.of(), MessageParity.problems(en, nl));
        assertEquals(List.of("click", "name"), MessageParity.placeholders("<click> <gray><name>").stream().sorted().toList());
    }

    @Test
    void usageHintsMayNameTheirArgumentsDifferently() {
        Map<String, String> en = Map.of("usage", "/stats <player>");
        Map<String, String> nl = Map.of("usage", "/stats <speler>");
        assertEquals(1, MessageParity.problems(en, nl).size());
        assertEquals(List.of(), MessageParity.problems(en, nl, java.util.Set.of("usage")));
        assertEquals(1, MessageParity.problems(en, Map.of("usage", "/stats"), java.util.Set.of("usage")).size(), "but not in count");
    }

    @Test
    void versionKeyIsNotCompared() {
        assertEquals(List.of(), MessageParity.problems(Map.of("version", "1"), Map.of()));
    }
}
