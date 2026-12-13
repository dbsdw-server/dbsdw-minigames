package be.dbsdw.minigames.quests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
        QuestLoader loader = QuestLoader.lenient();
        QuestBook book = loader.load(YamlConfiguration.loadConfiguration(new InputStreamReader(
                QuestsTest.class.getResourceAsStream("/quests.yml"), StandardCharsets.UTF_8)));
        assertEquals(List.of(), loader.problems());
        return book;
    }

    @Test
    void bundledQuestsLoadWithBothLanguagesInEveryTier() {
        QuestBook book = bundled();
        assertTrue(book.all().size() >= 500, "500+ quests, got " + book.all().size());
        for (Rank tier : Rank.values()) {
            assertFalse(book.tier(tier).isEmpty(), "no quests in " + tier);
            assertTrue(book.pool(Quest.Pool.DAILY).stream().anyMatch(q -> q.tier() == tier), "no daily quests for " + tier);
            assertTrue(book.pool(Quest.Pool.WEEKLY).stream().anyMatch(q -> q.tier() == tier), "no weekly quests for " + tier);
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
        assertEquals(Snapshot.State.LOCKED, s.state(bundled().quest("ore-iron-2")));
    }

    @Test
    void grinderRankOpensTiersAndStatsCountBackInTime() {
        QuestBook book = bundled();
        Map<String, Long> values = new HashMap<>();
        values.put("CRAFT_ITEM:TORCH", 5000L);
        Snapshot s = Snapshot.of(book, new PlayerProgress(), new Stats(values, List.of("minecraft:adventure/sleep_in_bed")), Rank.SKILLED);
        assertTrue(s.open(Rank.SKILLED));
        assertFalse(s.open(Rank.EXPERT));
        assertEquals(Snapshot.State.READY, s.state(book.quest("craft-torch-1")), "counted back in time");
        assertEquals(Snapshot.State.READY, s.state(book.quest("milestone-sleep")));
        assertEquals(Rank.SKILLED, s.level());
    }

    @Test
    void deliverGoalsCountHandInsAndClaimedStaysClaimed() {
        QuestBook book = bundled();
        Quest quest = book.quest("ore-coal-1");
        PlayerProgress progress = new PlayerProgress();
        progress.deliver("ore-coal-1", "g2", 5);
        Snapshot s = Snapshot.of(book, progress, new Stats(Map.of(), List.of()), Rank.APPRENTICE);
        assertEquals(5, s.goal(quest, 1));
        progress.deliver("ore-coal-1", "g2", 50);
        s = Snapshot.of(book, progress, new Stats(Map.of(), List.of()), Rank.APPRENTICE);
        assertEquals(8, s.goal(quest, 1), "capped at the amount");
        assertTrue(progress.claim("ore-coal-1"));
        assertFalse(progress.claim("ore-coal-1"), "a second claim must not pay again");
        s = Snapshot.of(book, progress, new Stats(Map.of(), List.of()), Rank.APPRENTICE);
        assertEquals(Snapshot.State.CLAIMED, s.state(quest));
        assertEquals(1, progress.claimedCount());
    }

    @Test
    void completingQuestsOpensTheNextTierWithoutTheRank() {
        QuestBook small = new QuestBook(List.of(
                quest("a", Rank.BEGINNER), quest("b", Rank.BEGINNER), quest("c", Rank.APPRENTICE)), Map.of(Rank.APPRENTICE, 100));
        PlayerProgress progress = new PlayerProgress();
        progress.deliver("a", "g", 1);
        Snapshot s = Snapshot.of(small, progress, new Stats(Map.of(), List.of()), Rank.BEGINNER);
        assertFalse(s.open(Rank.APPRENTICE));
        progress.deliver("b", "g", 1);
        s = Snapshot.of(small, progress, new Stats(Map.of(), List.of()), Rank.BEGINNER);
        assertTrue(s.open(Rank.APPRENTICE));
    }

    @Test
    void shippedBookNeedsAGrowingShareOfEachTier() {
        QuestBook book = bundled();
        assertEquals(0, book.needed(Rank.BEGINNER));
        int previous = 0;
        for (Rank tier : List.of(Rank.APPRENTICE, Rank.SKILLED, Rank.EXPERT, Rank.MASTER)) {
            int size = book.tier(tier.previous()).size();
            assertTrue(book.needed(tier) > previous, tier + " must need more than the tier before");
            assertTrue(book.needed(tier) < size, tier + " must stay below the whole tier");
            previous = book.needed(tier);
        }
        assertEquals((int) Math.ceil(book.tier(Rank.BEGINNER).size() * 0.25), book.needed(Rank.APPRENTICE));
    }

    @Test
    void aMissingUnlockPercentFailsLoudly() {
        assertThrows(IllegalArgumentException.class, () -> QuestLoader.lenient().load(new YamlConfiguration()));
    }

    @Test
    void statGoalsSumSubjectsAndDivideByPer() {
        Goal hours = new Goal("h", Goal.Kind.STAT, "PLAY_ONE_MINUTE", List.of(), 5, 72_000, Text.EMPTY);
        Quest quest = new Quest("q", Rank.BEGINNER, "misc", "CLOCK", new Text("Q", "Q"), Text.EMPTY, List.of(hours), Reward.NONE);
        long value = Snapshot.current(quest, hours, new PlayerProgress(),
                new Stats(Map.of("PLAY_ONE_MINUTE", 3 * 72_000L + 10), List.of()));
        assertEquals(3, value);
    }

    @Test
    void dailyQuestsCountFromWhenTheyWereHandedOut() {
        Goal fish = new Goal("fish", Goal.Kind.STAT, "FISH_CAUGHT", List.of(), 10, 1, Text.EMPTY);
        Quest daily = new Quest("fishing-day", Rank.BEGINNER, "fishing", "COD", new Text("F", "F"), Text.EMPTY,
                List.of(fish), Reward.NONE, Quest.Pool.DAILY);
        QuestBook book = new QuestBook(List.of(daily), Map.of());
        PlayerProgress progress = new PlayerProgress();
        progress.assign(Quest.Pool.DAILY, "2026-12-01", List.of("fishing-day"), Map.of("fishing-day.fish", 100L));
        Snapshot s = Snapshot.of(book, progress, new Stats(Map.of("FISH_CAUGHT", 104L), List.of()), Rank.BEGINNER);
        assertEquals(4, s.goal(daily, 0), "only fish caught since the quest was given");
        assertEquals(List.of(daily), s.periodic(Quest.Pool.DAILY));
        s = Snapshot.of(book, progress, new Stats(Map.of("FISH_CAUGHT", 111L), List.of()), Rank.BEGINNER);
        assertEquals(Snapshot.State.READY, s.state(daily));
        assertTrue(progress.claim(progress.key(daily)));
        // next day: a fresh assignment forgets the claim
        progress.assign(Quest.Pool.DAILY, "2026-12-02", List.of("fishing-day"), Map.of("fishing-day.fish", 111L));
        s = Snapshot.of(book, progress, new Stats(Map.of("FISH_CAUGHT", 111L), List.of()), Rank.BEGINNER);
        assertEquals(Snapshot.State.ACTIVE, s.state(daily));
        assertEquals(0, progress.claimedCount(), "daily claims are not story claims");
    }

    @Test
    void pickStaysAtOrBelowTheRankAndIsRepeatable() {
        List<Quest> pool = List.of(daily("b", Rank.BEGINNER), daily("a", Rank.APPRENTICE), daily("s", Rank.SKILLED),
                daily("m", Rank.MASTER));
        List<Quest> picks = QuestService.pick(pool, Rank.APPRENTICE, new java.util.Random(7), 3);
        assertEquals(2, picks.size());
        assertTrue(picks.stream().allMatch(q -> q.tier().ordinal() <= Rank.APPRENTICE.ordinal()));
        assertEquals(picks, QuestService.pick(pool, Rank.APPRENTICE, new java.util.Random(7), 3));
    }

    @Test
    void streakCountsDaysInARow() {
        PlayerProgress progress = new PlayerProgress();
        assertEquals(1, progress.streakDay("2026-12-01", "2026-11-30"));
        assertEquals(1, progress.streakDay("2026-12-01", "2026-11-30"), "same day counts once");
        assertEquals(2, progress.streakDay("2026-12-02", "2026-12-01"));
        assertEquals(1, progress.streakDay("2026-12-05", "2026-12-04"), "a missed day starts over");
    }

    @Test
    void newGoalKindsReadLiveState() {
        StatSource live = new StatSource() {
            public long statistic(String stat, String subject) { return 0; }
            public boolean advancement(String key) { return false; }
            public int advancementsDone() { return 0; }
            public long counter(String key) { return "brewed".equals(key) ? 12 : 0; }
            public int level() { return 31; }
            public int wearing(List<String> materials, String enchantment, int minLevel) { return materials.size() == 4 ? 3 : 0; }
            public int enchantment(String enchantment) { return "sharpness".equals(enchantment) ? 4 : 0; }
        };
        Quest quest = new Quest("x", Rank.BEGINNER, "misc", "STONE", new Text("X", "X"), Text.EMPTY, List.of(
                new Goal("brew", Goal.Kind.COUNTER, null, List.of("brewed"), 10, 1, Text.EMPTY),
                new Goal("lvl", Goal.Kind.LEVEL, null, List.of(), 30, 1, Text.EMPTY),
                new Goal("wear", Goal.Kind.WEAR, null, List.of("A", "B", "C", "D"), 4, 1, Text.EMPTY),
                new Goal("ench", Goal.Kind.ENCHANT, null, List.of(), 5, 1, Text.EMPTY, "sharpness", 5)), Reward.NONE);
        PlayerProgress progress = new PlayerProgress();
        assertEquals(10, Snapshot.current(quest, quest.goals().get(0), progress, live));
        assertEquals(30, Snapshot.current(quest, quest.goals().get(1), progress, live));
        assertEquals(3, Snapshot.current(quest, quest.goals().get(2), progress, live));
        assertEquals(4, Snapshot.current(quest, quest.goals().get(3), progress, live));
    }

    private static Quest daily(String id, Rank tier) {
        return new Quest(id, tier, "misc", "STONE", new Text(id, id), Text.EMPTY,
                List.of(new Goal("g", Goal.Kind.STAT, "JUMP", List.of(), 1, 1, Text.EMPTY)), Reward.NONE, Quest.Pool.DAILY);
    }

    private static Quest quest(String id, Rank tier) {
        return new Quest(id, tier, "misc", "STONE", new Text(id, id), Text.EMPTY,
                List.of(new Goal("g", Goal.Kind.DELIVER, null, List.of("STONE"), 1, 1, Text.EMPTY)), Reward.NONE);
    }
}
