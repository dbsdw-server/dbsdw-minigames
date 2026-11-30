package be.dbsdw.minigames.quests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.lang.Lang;
import be.dbsdw.minigames.progress.Rank;
import be.dbsdw.minigames.progress.StatSource;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class QuestsTest {
    /** Statistics from a map ("STAT:SUBJECT" or "STAT"), advancements from a list. */
    private record Stats(Map<String, Long> values, List<String> done) implements StatSource {
        @Override
        public long statistic(String stat, String subject) {
            return values.getOrDefault(subject == null ? stat : stat + ":" + subject, 0L);
        }

        @Override
        public boolean advancement(String key) {
            return done.contains(key);
        }

        @Override
        public int advancementsDone() {
            return done.size();
        }
    }

    private static QuestBook bundled() {
        QuestLoader loader = new QuestLoader(e -> e.startsWith("#") ? List.of("OAK_LOG") : List.of(e), (s, m) -> null, m -> null);
        QuestBook book = loader.load(YamlConfiguration.loadConfiguration(new InputStreamReader(
                QuestsTest.class.getResourceAsStream("/quests.yml"), StandardCharsets.UTF_8)));
        assertEquals(List.of(), loader.problems());
        return book;
    }

    @Test
    void bundledQuestsLoadWithBothLanguagesInEveryTier() {
        QuestBook book = bundled();
        for (Rank tier : Rank.values()) {
            assertFalse(book.tier(tier).isEmpty(), "no quests in " + tier);
        }
        for (Quest quest : book.all()) {
            assertFalse(quest.name().get(Lang.NL).equals(quest.name().get(Lang.EN)) && quest.name().nl().isBlank(), quest.id());
            for (Goal goal : quest.goals()) {
                assertFalse(goal.text().en().isBlank(), quest.id() + "." + goal.id());
                assertFalse(goal.text().nl().isBlank(), quest.id() + "." + goal.id() + " has no Dutch text");
            }
        }
    }

    @Test
    void newPlayerSeesOnlyBeginner() {
        Snapshot s = Snapshot.of(bundled(), new PlayerProgress(), new Stats(Map.of(), List.of()), Rank.BEGINNER);
        assertTrue(s.open(Rank.BEGINNER));
        assertFalse(s.open(Rank.APPRENTICE));
        assertEquals(Snapshot.State.LOCKED, s.state(bundled().quest("iron-age")));
    }

    @Test
    void grinderRankOpensTiersAndStatsCountBackInTime() {
        QuestBook book = bundled();
        Map<String, Long> values = new HashMap<>();
        values.put("MINE_BLOCK:OAK_LOG", 500L);
        values.put("CRAFT_ITEM:CRAFTING_TABLE", 3L);
        Snapshot s = Snapshot.of(book, new PlayerProgress(), new Stats(values, List.of("minecraft:story/mine_stone")), Rank.SKILLED);
        assertTrue(s.open(Rank.SKILLED));
        assertFalse(s.open(Rank.EXPERT));
        assertEquals(Snapshot.State.READY, s.state(book.quest("first-tools")));
        assertEquals(Rank.SKILLED, s.level());
    }

    @Test
    void deliverGoalsCountHandInsAndClaimedStaysClaimed() {
        QuestBook book = bundled();
        Quest quest = book.quest("iron-age");
        PlayerProgress progress = new PlayerProgress();
        progress.deliver("iron-age", "hand-in", 20);
        Snapshot s = Snapshot.of(book, progress, new Stats(Map.of(), List.of()), Rank.APPRENTICE);
        assertEquals(20, s.goal(quest, 2));
        progress.deliver("iron-age", "hand-in", 50);
        s = Snapshot.of(book, progress, new Stats(Map.of(), List.of()), Rank.APPRENTICE);
        assertEquals(32, s.goal(quest, 2), "capped at the amount");
        assertTrue(progress.claim("iron-age"));
        assertFalse(progress.claim("iron-age"), "a second claim must not pay again");
        s = Snapshot.of(book, progress, new Stats(Map.of(), List.of()), Rank.APPRENTICE);
        assertEquals(Snapshot.State.CLAIMED, s.state(quest));
    }

    @Test
    void completingQuestsOpensTheNextTierWithoutTheRank() {
        QuestBook small = new QuestBook(List.of(
                quest("a", Rank.BEGINNER), quest("b", Rank.BEGINNER), quest("c", Rank.APPRENTICE)), 2);
        PlayerProgress progress = new PlayerProgress();
        progress.deliver("a", "g", 1);
        Snapshot s = Snapshot.of(small, progress, new Stats(Map.of(), List.of()), Rank.BEGINNER);
        assertFalse(s.open(Rank.APPRENTICE));
        progress.deliver("b", "g", 1);
        s = Snapshot.of(small, progress, new Stats(Map.of(), List.of()), Rank.BEGINNER);
        assertTrue(s.open(Rank.APPRENTICE));
    }

    @Test
    void statGoalsSumSubjectsAndDivideByPer() {
        Goal hours = new Goal("h", Goal.Kind.STAT, "PLAY_ONE_MINUTE", List.of(), 5, 72_000, Text.EMPTY);
        Quest quest = new Quest("q", Rank.BEGINNER, "misc", "CLOCK", new Text("Q", "Q"), Text.EMPTY, List.of(hours), Reward.NONE);
        long value = Snapshot.current(quest, hours, new PlayerProgress(),
                new Stats(Map.of("PLAY_ONE_MINUTE", 3 * 72_000L + 10), List.of()));
        assertEquals(3, value);
    }

    private static Quest quest(String id, Rank tier) {
        return new Quest(id, tier, "misc", "STONE", new Text(id, id), Text.EMPTY,
                List.of(new Goal("g", Goal.Kind.DELIVER, null, List.of("STONE"), 1, 1, Text.EMPTY)), Reward.NONE);
    }
}
