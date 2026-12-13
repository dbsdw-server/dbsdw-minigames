package be.dbsdw.minigames.core.stats;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import be.dbsdw.minigames.core.rating.Rating;
import be.dbsdw.minigames.core.reward.Payout;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StatsStoreLedgerTest {
    private static final UUID A = new UUID(0, 1);
    private static final UUID B = new UUID(0, 2);
    @TempDir
    Path dir;
    private StatsStore store;

    @BeforeEach
    void open() {
        store = StatsStore.open(dir.resolve("stats.db"), Logger.getLogger("test"));
        assertNotNull(store);
    }

    @AfterEach
    void close() {
        store.close();
    }

    @Test
    void ratingsRoundTripAndStayOutOfStats() throws Exception {
        store.saveRatings("paintball", Map.of(A, new Rating(1016.5, 3))).get();
        Map<UUID, Rating> read = store.ratings("paintball", List.of(A, B)).get();
        assertEquals(Map.of(A, new Rating(1016.5, 3)), read);
        assertFalse(store.profile("a").get().isPresent());
    }

    @Test
    void historyCountsSameOpponentsInWindowAndTodaysMoney() throws Exception {
        store.recordPayout(A, "a", "paintball", 50, "b", 1_000).get();
        store.recordPayout(A, "a", "paintball", 50, "b", 5_000).get();
        store.recordPayout(A, "a", "paintball", 0, "b", 6_000).get();
        store.recordPayout(A, "a", "paintball", 70, "c", 6_500).get();
        StatsStore.History h = store.payoutHistory(A, "b", 2_000, 4_000).get();
        assertEquals(2, h.sameOpponents());
        assertEquals(120, h.earnedToday());
    }

    @Test
    void unconfirmedSkipsZeroAndConfirmIsIdempotent() throws Exception {
        store.recordPayout(A, "a", "paintball", 50, "b", 1_000).get();
        store.recordPayout(B, "b", "paintball", 0, "a", 1_000).get();
        store.recordPayout(B, "b", "paintball", 17, "a", 1_000).get();
        List<Payout> open = store.unconfirmedPayouts(200).get();
        assertEquals(2, open.size());
        assertEquals(A, open.get(0).player());
        assertEquals(50, open.get(0).amount());
        assertEquals(1, store.confirmPayouts(List.of(open.get(0).id())).get());
        assertEquals(0, store.confirmPayouts(List.of(open.get(0).id())).get());
        assertEquals(1, store.unconfirmedPayouts(200).get().size());
    }

    @Test
    void eventPayoutIsOwedButOutsideTheDailyCapAndTheSameOpponentsRule() throws Exception {
        store.recordPayout(A, "a", "paintball", 70, "b", 5_000).get();
        store.recordPayout(A, "a", "paintball", 1000, "event", 6_000).get();
        store.recordPayout(B, "b", "paintball", 1000, "event", 6_000).get();
        List<Payout> open = store.unconfirmedPayouts(200).get();
        assertEquals(List.of(70L, 1000L, 1000L), open.stream().map(Payout::amount).toList());
        StatsStore.History withBoth = store.payoutHistory(A, "b", 2_000, 4_000).get();
        assertEquals(70, withBoth.earnedToday());
        assertEquals(1, withBoth.sameOpponents());
        assertEquals(0, store.payoutHistory(B, "a", 2_000, 4_000).get().earnedToday());
        assertEquals(0, store.payoutHistory(B, "event", 2_000, 4_000).get().earnedToday());
    }
}
