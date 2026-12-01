package be.dbsdw.minigames.core.queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.core.api.ModeSpec;
import be.dbsdw.minigames.core.api.PublicQueueRules;
import be.dbsdw.minigames.core.arena.ArenaDefinition;
import be.dbsdw.minigames.core.arena.ArenaPool;
import be.dbsdw.minigames.core.arena.Pos;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The wait clock of a public queue with {@link PublicQueueRules}: notice at 60 s, start at 120 s. */
class PublicQueueBookTest {
    private static final ModeSpec BASE = new ModeSpec("t", "w", "W", 2, 2, 8, Set.of());
    private static final PublicQueueRules RULES = new PublicQueueRules(1, 3, 60, 120);
    private static final String KEY = BASE.key();
    private final List<UUID> p = IntStream.range(0, 8).mapToObj(i -> new UUID(0, i)).toList();
    private ArenaPool pool;
    private QueueBook book;

    @BeforeEach
    void setUp() {
        ArenaDefinition a = ArenaDefinition.empty("a", "world")
                .withCorner(1, new Pos(0, 0, 0, 0, 0)).withCorner(2, new Pos(10, 10, 10, 0, 0))
                .withModes(Set.of(KEY))
                .withSpawn(0, new Pos(1, 1, 1, 0, 0)).withSpawn(1, new Pos(9, 1, 9, 0, 0));
        pool = new ArenaPool(List.of(a));
        book = new QueueBook(pool, new QueueTimings(15, 10), new Random(1));
        book.addQueue(KEY, RULES.apply(BASE), RULES);
    }

    private List<QueueEvent> ticks(int n) {
        List<QueueEvent> events = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            events.addAll(book.tick());
        }
        return events;
    }

    private void join(int... players) {
        for (int i : players) {
            book.toggle(p.get(i), KEY);
        }
    }

    private static long count(List<QueueEvent> events, Class<?> type) {
        return events.stream().filter(type::isInstance).count();
    }

    private static int countdownSeconds(List<QueueEvent> events) {
        return events.stream().filter(e -> e instanceof QueueEvent.CountdownStarted)
                .mapToInt(e -> ((QueueEvent.CountdownStarted) e).seconds()).findFirst().orElse(-1);
    }

    @Test
    void twoPlayersWaitForTheClock() {
        join(0, 1);
        assertEquals(0, count(ticks(119 * 20), QueueEvent.CountdownStarted.class));
        assertEquals(15, countdownSeconds(ticks(20)));
    }

    @Test
    void sixPlayersStartAtOnce() {
        join(0, 1, 2, 3, 4, 5);
        assertEquals(10, countdownSeconds(ticks(1)));
    }

    @Test
    void startTakesAtMostSix() {
        join(0, 1, 2, 3, 4, 5, 6);
        List<QueueEvent> events = ticks(11 * 20);
        QueueEvent.Start start = (QueueEvent.Start) events.stream()
                .filter(e -> e instanceof QueueEvent.Start).findFirst().orElseThrow();
        assertEquals(6, start.players().size());
        assertEquals(List.of(p.get(6)), book.queued(KEY));
    }

    @Test
    void noticeOnceAtSixtySeconds() {
        join(0);
        List<QueueEvent> first = ticks(60 * 20);
        assertEquals(1, count(first, QueueEvent.WaitNotice.class));
        QueueEvent.WaitNotice notice = (QueueEvent.WaitNotice) first.stream()
                .filter(e -> e instanceof QueueEvent.WaitNotice).findFirst().orElseThrow();
        assertEquals(60, notice.secondsLeft());
        assertEquals(List.of(p.get(0)), notice.queued());
        assertEquals(0, count(ticks(50 * 20), QueueEvent.WaitNotice.class));
    }

    @Test
    void lonePlayerIsToldOnceAndSecondStartsIt() {
        join(0);
        assertEquals(1, count(ticks(125 * 20), QueueEvent.NeedOneMore.class));
        assertEquals(0, count(ticks(60 * 20), QueueEvent.NeedOneMore.class));
        join(1);
        assertEquals(15, countdownSeconds(ticks(1)));
    }

    @Test
    void clockMovesToNextLongestWaiter() {
        join(0);
        ticks(100 * 20);
        join(1);
        ticks(10 * 20);
        join(2);
        assertEquals(110, book.waitedSeconds(KEY).getAsInt());
        book.remove(p.get(0));
        assertEquals(10, book.waitedSeconds(KEY).getAsInt());
    }

    @Test
    void emptyQueueHasNoClock() {
        assertTrue(book.waitedSeconds(KEY).isEmpty());
    }

    @Test
    void requeuedPlayersDoNotWaitAgain() {
        join(0, 1);
        List<QueueEvent> events = ticks(136 * 20);
        QueueEvent.Start start = (QueueEvent.Start) events.stream()
                .filter(e -> e instanceof QueueEvent.Start).findFirst().orElseThrow();
        pool.release(start.arena().name());
        book.requeueFront(KEY, start.players());
        assertEquals(15, countdownSeconds(ticks(1)));
    }

    @Test
    void countdownCancelledKeepsClock() {
        join(0, 1);
        ticks(121 * 20);
        book.remove(p.get(1));
        assertEquals(1, count(ticks(1), QueueEvent.CountdownCancelled.class));
        join(1);
        assertEquals(15, countdownSeconds(ticks(1)));
    }
}
