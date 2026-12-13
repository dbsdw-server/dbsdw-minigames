package be.dbsdw.minigames.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.event.rules.EventMachine;
import be.dbsdw.minigames.event.rules.EventState;
import be.dbsdw.minigames.event.rules.EventTimes;
import be.dbsdw.minigames.event.rules.Phase;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EventStoreTest {
    private static final Instant T = Instant.parse("2026-12-15T13:00:00Z");
    private final List<String> severe = new ArrayList<>();
    private final Logger log = Logger.getAnonymousLogger();

    EventStoreTest() {
        log.setUseParentHandlers(false);
        log.addHandler(new java.util.logging.Handler() {
            @Override
            public void publish(java.util.logging.LogRecord record) {
                if (record.getLevel() == Level.SEVERE) {
                    severe.add(record.getMessage());
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
    }

    private static EventState sample() {
        EventTimes times = new EventTimes(T, T.plusSeconds(3600), T.plusSeconds(5400), Duration.ofMinutes(2),
                Duration.ofMinutes(5), 2, 16);
        EventState state = new EventState();
        EventMachine machine = new EventMachine(times, state);
        machine.tick(T, List.of());
        state.join(new UUID(5, 1), "Alice");
        state.join(new UUID(5, 2), "Bob");
        return state;
    }

    @Test
    void aSavedStateComesBackWithTheSameQueuePhaseAndNames(@TempDir Path dir) {
        Path file = dir.resolve("event.yml");
        EventStore store = new EventStore(file, Runnable::run, log);
        EventState state = sample();
        store.save(state);
        EventState back = store.load().orElseThrow();
        assertEquals(state.queue(), back.queue());
        assertEquals("Bob", back.name(new UUID(5, 2)));
        assertEquals(Phase.SIGNUP, back.phase());
        assertEquals(state.nextStart(), back.nextStart());
        assertEquals(state.save(), back.save());
        assertEquals(List.of(), severe);
    }

    @Test
    void theFileIsWrittenThroughATempFileThatIsMovedAway(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("sub").resolve("event.yml");
        List<Path> seenTemp = new ArrayList<>();
        EventStore store = new EventStore(file, command -> {
            command.run();
            seenTemp.add(file.resolveSibling("event.yml.tmp"));
        }, log);
        store.save(sample());
        assertTrue(Files.exists(file));
        assertFalse(Files.exists(seenTemp.get(0)), "no temp file is left");
        assertTrue(Files.readString(file).contains("Alice"));
    }

    @Test
    void aMissingFileGivesNothingWithoutAnError(@TempDir Path dir) {
        assertEquals(Optional.empty(), new EventStore(dir.resolve("event.yml"), Runnable::run, log).load());
        assertEquals(List.of(), severe);
    }

    @Test
    void aBrokenFileIsKeptAsBrokenAndTheEventStartsFresh(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("event.yml");
        Files.writeString(file, "phase: [unclosed\n  - nonsense: : :\n");
        EventStore store = new EventStore(file, Runnable::run, log);
        assertEquals(Optional.empty(), store.load());
        assertFalse(Files.exists(file));
        assertTrue(Files.exists(dir.resolve("event.yml.broken")));
        assertEquals(1, severe.size());
        // The next save starts a new file next to the kept one.
        store.save(new EventState());
        assertTrue(Files.exists(file));
        assertTrue(Files.exists(dir.resolve("event.yml.broken")));
    }

    @Test
    void aFileWithoutAPhaseCountsAsBroken(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("event.yml");
        Files.writeString(file, "round: 3\n");
        assertEquals(Optional.empty(), new EventStore(file, Runnable::run, log).load());
        assertTrue(Files.exists(dir.resolve("event.yml.broken")));
        assertEquals(1, severe.size());
    }

    @Test
    void writesOnAnExecutorStayInOrderAndTheLastStateWins(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("event.yml");
        ExecutorService io = Executors.newSingleThreadExecutor();
        EventStore store = new EventStore(file, io, log);
        EventState state = sample();
        for (int i = 0; i < 50; i++) {
            state.join(new UUID(9, i), "P" + i);
            store.save(state);
        }
        io.shutdown();
        assertTrue(io.awaitTermination(10, TimeUnit.SECONDS));
        EventState back = store.load().orElseThrow();
        assertEquals(52, back.queue().size());
        assertEquals(state.queue(), back.queue());
    }

    @Test
    void saveNowWritesOnTheCallingThreadAndSaveAfterShutdownDoesNotLoseTheState(@TempDir Path dir) {
        Path file = dir.resolve("event.yml");
        ExecutorService io = Executors.newSingleThreadExecutor();
        EventStore store = new EventStore(file, io, log);
        io.shutdown();
        store.save(sample());
        assertEquals(2, store.load().orElseThrow().queue().size());
        EventState more = sample();
        more.join(new UUID(5, 3), "Carol");
        store.saveNow(more);
        assertEquals(3, store.load().orElseThrow().queue().size());
    }
}
