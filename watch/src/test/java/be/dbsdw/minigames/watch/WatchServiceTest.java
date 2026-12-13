package be.dbsdw.minigames.watch;

import static be.dbsdw.minigames.watch.TestFlags.answer;
import static be.dbsdw.minigames.watch.TestFlags.flag;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WatchServiceTest {
    @TempDir
    Path dir;

    private final AtomicLong now = new AtomicLong(1_000_000);
    private final List<String> levels = new ArrayList<>();
    private final List<JsonObject> commands = new ArrayList<>();
    private final List<String> archived = new ArrayList<>();
    private CompletableFuture<JsonObject> blocks = CompletableFuture.completedFuture(null);

    private final class FakeDecider implements Decider {
        final List<JsonObject> checkpoints = new ArrayList<>();
        final List<JsonObject> escalations = new ArrayList<>();
        Answer answer = answer(0.9, 0.05, 0.05, WatchLevel.REST);
        boolean down;
        boolean refuse;
        JsonArray pending = new JsonArray();

        @Override
        public CompletableFuture<Answer> decide(JsonObject checkpoint) {
            checkpoints.add(checkpoint);
            if (refuse) {
                return CompletableFuture.failedFuture(new IOException("/checkpoint answered HTTP 400: too long"));
            }
            return down ? CompletableFuture.failedFuture(new IOException("down"))
                    : CompletableFuture.completedFuture(answer);
        }

        @Override
        public CompletableFuture<Void> escalate(JsonObject escalation) {
            escalations.add(escalation);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<JsonArray> commands(String server) {
            JsonArray out = pending;
            pending = new JsonArray();
            return CompletableFuture.completedFuture(out);
        }

        @Override
        public CompletableFuture<JsonObject> generic(JsonObject request) {
            return CompletableFuture.failedFuture(new IOException("not used"));
        }

        @Override
        public CompletableFuture<Void> result(JsonObject result) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public String describe() {
            return "fake";
        }
    }

    private WatchService service(FakeDecider decider, boolean shadow) {
        WatchService.Hooks hooks = new WatchService.Hooks() {
            @Override
            public void levelChanged(UUID id, WatchLevel before, WatchLevel after) {
                levels.add((before == null ? "-" : before.key()) + ">" + (after == null ? "-" : after.key()));
            }

            @Override
            public JsonArray recording(UUID id) {
                JsonArray a = new JsonArray();
                a.add(1);
                return a;
            }

            @Override
            public void command(JsonObject command) {
                commands.add(command);
            }

            @Override
            public CompletableFuture<JsonObject> blocks(UUID id, JsonArray recording) {
                return blocks;
            }

            @Override
            public void flag(UUID id, String name, Flag flag) {
                archived.add(name + ":" + flag.check());
            }
        };
        return new WatchService(new WatchService.Settings("survival", decider, Cadence.defaults(),
                Escalation.defaults(), shadow), dir, 10, Logger.getLogger("test"), now::get, hooks);
    }

    @Test
    void eightFlagsMakeOneCheckpointAndTheAnswerSetsTheLevel() throws IOException {
        FakeDecider d = new FakeDecider();
        WatchService s = service(d, true);
        UUID id = UUID.randomUUID();
        for (int i = 0; i < 8; i++) {
            s.onFlag(id, "Steve", flag(now.get(), "Jump A"));
        }
        assertEquals(1, d.checkpoints.size());
        assertEquals(WatchLevel.REST, s.watch(id).level());
        assertEquals(List.of("->normal", "normal>rest"), levels);
        String log = Files.readString(dir.resolve("decisions.jsonl"));
        assertTrue(log.contains("\"after\":\"rest\""), log);
    }

    @Test
    void shadowModeLogsEscalationsInsteadOfSendingThem() throws IOException {
        FakeDecider d = new FakeDecider();
        d.answer = answer(0.02, 0.97, 0.01, WatchLevel.ALERT);
        WatchService s = service(d, true);
        UUID id = UUID.randomUUID();
        for (int i = 0; i < 2; i++) { // KillAura counts 4: two flags = one checkpoint
            s.onFlag(id, "Steve", flag(now.get(), "KillAura A"));
        }
        assertEquals(0, d.escalations.size());
        assertTrue(Files.readString(dir.resolve("escalations.jsonl")).contains("\"shadow\":true"));
        assertEquals(WatchLevel.CLOSE, s.watch(id).level());
    }

    @Test
    void liveModeSendsTheCaseWithTheRecording() {
        FakeDecider d = new FakeDecider();
        d.answer = answer(0.02, 0.97, 0.01, WatchLevel.ALERT);
        WatchService s = service(d, false);
        UUID id = UUID.randomUUID();
        for (int i = 0; i < 8; i++) {
            s.onFlag(id, "Steve", flag(now.get(), "KillAura A"));
        }
        // one new case with the recording; the later high answers are evidence for it, without a recording
        assertEquals(1, d.escalations.stream().filter(e -> !e.has("follows")).count());
        assertEquals(1, d.escalations.getFirst().getAsJsonArray("recording").size());
        d.escalations.stream().skip(1).forEach(e -> assertFalse(e.has("recording")));
    }

    @Test
    void theCaseCarriesTheBlockSnapshotOnceItIsTaken() {
        FakeDecider d = new FakeDecider();
        d.answer = answer(0.02, 0.97, 0.01, WatchLevel.ALERT);
        blocks = new CompletableFuture<>();
        WatchService s = service(d, false);
        UUID id = UUID.randomUUID();
        for (int i = 0; i < 2; i++) {
            s.onFlag(id, "Steve", flag(now.get(), "KillAura A"));
        }
        assertEquals(0, d.escalations.size(), "waits for the snapshot");
        JsonObject snapshot = new JsonObject();
        snapshot.addProperty("world", "world");
        blocks.complete(snapshot);
        assertEquals(1, d.escalations.size());
        assertEquals("world", d.escalations.getFirst().getAsJsonObject("blocks").get("world").getAsString());
    }

    @Test
    void aFailedSnapshotStillSendsTheCase() {
        FakeDecider d = new FakeDecider();
        d.answer = answer(0.02, 0.97, 0.01, WatchLevel.ALERT);
        blocks = CompletableFuture.failedFuture(new IllegalStateException("region"));
        WatchService s = service(d, false);
        UUID id = UUID.randomUUID();
        for (int i = 0; i < 2; i++) {
            s.onFlag(id, "Steve", flag(now.get(), "KillAura A"));
        }
        assertEquals(1, d.escalations.size());
        assertTrue(!d.escalations.getFirst().has("blocks"));
    }

    @Test
    void everyFlagGoesToTheArchive() {
        WatchService s = service(new FakeDecider(), true);
        UUID id = UUID.randomUUID();
        s.onFlag(id, "Steve", flag(now.get(), "Jump A"));
        s.onFlag(id, "Steve", flag(now.get(), "Speed B"));
        assertEquals(List.of("Steve:Jump A", "Steve:Speed B"), archived);
    }

    @Test
    void unreachableDeciderQueuesAndRetriesLater() throws IOException {
        FakeDecider d = new FakeDecider();
        d.down = true;
        WatchService s = service(d, true);
        UUID id = UUID.randomUUID();
        for (int i = 0; i < 8; i++) {
            s.onFlag(id, "Steve", flag(now.get(), "Jump A"));
        }
        assertTrue(s.deciderDown());
        assertEquals(WatchLevel.NORMAL, s.watch(id).level());
        s.retryQueue();
        assertEquals(1, Files.readAllLines(dir.resolve("queue.jsonl")).size(), "still down: kept");
        d.down = false;
        s.retryQueue();
        assertEquals(0, Files.readAllLines(dir.resolve("queue.jsonl")).size());
        assertTrue(Files.readString(dir.resolve("decisions.jsonl")).contains("\"late\":true"));
        assertEquals(WatchLevel.NORMAL, s.watch(id).level(), "late answers do not change the level");
    }

    @Test
    void refusedCheckpointsAreNotRetried() throws IOException {
        FakeDecider d = new FakeDecider();
        d.refuse = true;
        WatchService s = service(d, true);
        UUID id = UUID.randomUUID();
        for (int i = 0; i < 8; i++) {
            s.onFlag(id, "Steve", flag(now.get(), "Jump A"));
        }
        assertEquals(1, d.checkpoints.size());
        assertTrue(!Files.exists(dir.resolve("queue.jsonl")) || Files.readAllLines(dir.resolve("queue.jsonl")).isEmpty());
    }

    @Test
    void tickSendsTimedCheckpointsAndForgetsQuietPlayers() {
        FakeDecider d = new FakeDecider();
        WatchService s = service(d, true);
        UUID id = UUID.randomUUID();
        s.onFlag(id, "Steve", flag(now.get(), "Jump A"));
        now.addAndGet(10 * 60_000);
        s.tick();
        assertEquals(1, d.checkpoints.size());
        assertEquals(WatchLevel.REST, s.watch(id).level());
        now.addAndGet(31 * 60_000);
        s.tick();
        assertEquals(null, s.watch(id));
        assertEquals("rest>-", levels.getLast());
    }

    @Test
    void reviewBotCommandsSetLevelsOrGoToTheServer() {
        FakeDecider d = new FakeDecider();
        WatchService s = service(d, true);
        UUID id = UUID.randomUUID();
        JsonObject level = new JsonObject();
        level.addProperty("type", "level");
        level.addProperty("uuid", id.toString());
        level.addProperty("player", "Steve");
        level.addProperty("level", "close");
        JsonObject ban = new JsonObject();
        ban.addProperty("type", "ban");
        d.pending.add(level);
        d.pending.add(ban);
        s.pollCommands();
        assertEquals(WatchLevel.CLOSE, s.watch(id).level());
        assertEquals(1, commands.size());
    }
}
