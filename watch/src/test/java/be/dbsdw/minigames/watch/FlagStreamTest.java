package be.dbsdw.minigames.watch;

import static be.dbsdw.minigames.watch.TestFlags.flag;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FlagStreamTest {
    @TempDir
    Path dir;

    private final List<JsonObject> batches = new ArrayList<>();
    private boolean down;
    private boolean refuse;

    private final Decider stub = new StubDecider(TestFlags.answer(1, 0, 0, WatchLevel.REST));
    private final Decider decider = new Decider() {
        @Override
        public CompletableFuture<Answer> decide(JsonObject checkpoint) {
            return stub.decide(checkpoint);
        }

        @Override
        public CompletableFuture<Void> escalate(JsonObject escalation) {
            return stub.escalate(escalation);
        }

        @Override
        public CompletableFuture<JsonArray> commands(String server) {
            return stub.commands(server);
        }

        @Override
        public CompletableFuture<JsonObject> generic(JsonObject request) {
            return stub.generic(request);
        }

        @Override
        public CompletableFuture<Void> result(JsonObject result) {
            return stub.result(result);
        }

        @Override
        public String describe() {
            return "test";
        }

        @Override
        public CompletableFuture<Void> flags(JsonObject batch) {
            if (refuse) {
                return CompletableFuture.failedFuture(new IOException("/flags answered HTTP 400: bad"));
            }
            if (down) {
                return CompletableFuture.failedFuture(new IOException("connection refused"));
            }
            batches.add(batch);
            return CompletableFuture.completedFuture(null);
        }
    };

    private FlagStream stream() {
        return new FlagStream(dir.resolve("backlog.jsonl"), 10, () -> decider, () -> "survival",
                Logger.getLogger("test"));
    }

    @Test
    void flagsGoOutInBatchesWithTheServerName() {
        FlagStream s = stream();
        UUID id = UUID.randomUUID();
        for (int i = 0; i < FlagStream.BATCH + 3; i++) {
            s.add(id, "Steve", flag(1000 + i, "Jump A"));
        }
        s.flush().join();
        assertEquals(2, batches.size());
        assertEquals("survival", batches.getFirst().get("server").getAsString());
        assertEquals(FlagStream.BATCH, batches.get(0).getAsJsonArray("flags").size());
        assertEquals(3, batches.get(1).getAsJsonArray("flags").size());
        assertEquals(FlagStream.BATCH + 3, s.sent());
        assertEquals(0, s.waiting());
    }

    @Test
    void whileDownFlagsWaitOnDiskAndGoOutLater() {
        FlagStream s = stream();
        UUID id = UUID.randomUUID();
        down = true;
        s.add(id, "Steve", flag(1, "Jump A"));
        s.flush().join();
        assertTrue(s.down());
        assertEquals(1, s.backlog());
        down = false;
        s.add(id, "Steve", flag(2, "Jump B"));
        s.flush().join();
        // the fresh batch, then the one from disk
        assertFalse(s.down());
        assertEquals(2, batches.size());
        assertEquals(0, s.backlog());
    }

    @Test
    void theBacklogIsTriedEvenWithoutNewFlags() {
        FlagStream s = stream();
        UUID id = UUID.randomUUID();
        s.add(id, "Steve", flag(1, "Jump A"));
        down = true;
        s.flush().join();
        down = false;
        s.flush().join();
        assertEquals(1, batches.size());
        assertEquals(0, s.backlog());
    }

    @Test
    void aRefusedBatchIsDroppedNotRetried() {
        FlagStream s = stream();
        refuse = true;
        s.add(UUID.randomUUID(), "Steve", flag(1, "Jump A"));
        s.flush().join();
        assertEquals(0, s.backlog());
        assertFalse(s.down());
    }

    @Test
    void memoryIsCapped() {
        FlagStream s = stream();
        UUID id = UUID.randomUUID();
        for (int i = 0; i < FlagStream.MEMORY_MAX + 7; i++) {
            s.add(id, "Steve", flag(i, "Jump A"));
        }
        assertEquals(FlagStream.MEMORY_MAX, s.waiting());
        assertEquals(7, s.dropped());
    }

    @Test
    void jsonLeavesOutUnknownNumbersAndKeepsThePosition() {
        UUID id = UUID.randomUUID();
        JsonObject unknown = FlagStream.toJson(id, "Steve", flag(5, "Jump A"));
        assertFalse(unknown.has("ping"));
        assertFalse(unknown.has("x"));
        assertFalse(unknown.has("world"));
        JsonObject known = FlagStream.toJson(id, "Steve", flag(5, "Speed B", Set.of("ice", "knockback"), 0.9, 1.4));
        assertEquals(80, known.get("ping").getAsInt());
        assertEquals("world", known.get("world").getAsString());
        assertEquals(10.5, known.get("x").getAsDouble());
        assertEquals(-3.25, known.get("z").getAsDouble());
        JsonArray situation = known.getAsJsonArray("situation");
        assertEquals("ice", situation.get(0).getAsString());
        assertEquals("knockback", situation.get(1).getAsString());
        assertTrue(known.get("experimental").getAsBoolean());
    }
}
