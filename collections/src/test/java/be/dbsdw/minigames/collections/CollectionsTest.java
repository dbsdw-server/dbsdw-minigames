package be.dbsdw.minigames.collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.progress.StatSource;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class CollectionsTest {
    private record Stats(Map<String, Long> values) implements StatSource {
        @Override
        public long statistic(String stat, String subject) {
            return values.getOrDefault(stat + ":" + subject, 0L);
        }

        @Override
        public boolean advancement(String key) {
            return false;
        }

        @Override
        public int advancementsDone() {
            return 0;
        }

        @Override
        public long counter(String key) {
            return values.getOrDefault("counter:" + key, 0L);
        }
    }

    private static CollectionBook bundled() {
        CollectionLoader loader = CollectionLoader.lenient();
        CollectionBook book = loader.load(YamlConfiguration.loadConfiguration(new InputStreamReader(
                CollectionsTest.class.getResourceAsStream("/collections.yml"), StandardCharsets.UTF_8)));
        assertEquals(List.of(), loader.problems());
        return book;
    }

    @Test
    void bundledFileHasFourFullCategories() {
        CollectionBook book = bundled();
        assertEquals(List.of("resources", "decorative", "rare", "creatures"),
                book.categories().stream().map(CollectionBook.Category::key).toList());
        assertTrue(book.all().size() >= 350, "got " + book.all().size());
        for (CollectionBook.Category category : book.categories()) {
            assertFalse(book.category(category.key()).isEmpty(), category.key());
        }
    }

    @Test
    void itemsCountPickupsCraftsAndSmeltsBackInTime() {
        CollectionBook book = bundled();
        Entry iron = book.entry("item-iron_ingot");
        Stats stats = new Stats(Map.of("PICKUP:IRON_INGOT", 40L, "CRAFT_ITEM:IRON_INGOT", 9L, "counter:smelted/iron_ingot", 20L));
        assertEquals(69, Amounts.amount(iron, stats));
        assertEquals(1, iron.level(69));
        View view = View.of(book, new CollectionProgress(), stats);
        assertTrue(view.discovered(iron));
        assertEquals(1, view.claimable(iron));
        assertFalse(view.discovered(book.entry("item-diamond")));
    }

    @Test
    void creaturesCountKills() {
        CollectionBook book = bundled();
        Entry wither = book.entry("mob-wither");
        assertEquals(2, wither.level(Amounts.amount(wither, new Stats(Map.of("KILL_ENTITY:WITHER", 3L)))));
    }

    @Test
    void claimingIsOncePerLevelAndSeenItemsAreDiscoveredAtLevelZero() {
        CollectionBook book = bundled();
        Entry disc = book.entry("item-music_disc_cat");
        CollectionProgress progress = new CollectionProgress();
        assertTrue(progress.discover(disc.id()));
        View view = View.of(book, progress, new Stats(Map.of()));
        assertTrue(view.discovered(disc));
        assertEquals(0, view.level(disc));
        assertTrue(progress.claim("item-cobblestone", 0, 2));
        assertFalse(progress.claim("item-cobblestone", 0, 2), "a double click must not pay twice");
        assertEquals(2, progress.claimed("item-cobblestone"));
    }

    @Test
    void levelsMustGoUp() {
        try {
            new Entry("x", "resources", Entry.Kind.ITEM, "STONE", new long[] {5, 5}, new long[] {1, 1});
        } catch (IllegalArgumentException e) {
            return;
        }
        throw new AssertionError("expected a refusal");
    }
}
