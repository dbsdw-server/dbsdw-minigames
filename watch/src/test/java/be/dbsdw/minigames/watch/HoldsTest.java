package be.dbsdw.minigames.watch;

import static be.dbsdw.minigames.watch.TestFlags.answer;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HoldsTest {
    @TempDir
    Path dir;

    private final AtomicLong now = new AtomicLong(1_796_659_587_000L);
    private final Set<UUID> held = new HashSet<>();
    private final List<Hold> holdsMade = new ArrayList<>();

    private static Flag flag(long time, String check, String category) {
        return new Flag(time, check, category, 3, 20, false, "", FlagContext.unknown());
    }

    private final class Fake implements Decider {
        final List<JsonObject> checkpoints = new ArrayList<>();
        final List<JsonObject> escalations = new ArrayList<>();
        Answer answer = answer(0.9, 0.05, 0.05, WatchLevel.REST);

        public CompletableFuture<Answer> decide(JsonObject c) {
            checkpoints.add(c);
            return CompletableFuture.completedFuture(answer);
        }

        public CompletableFuture<Void> escalate(JsonObject e) {
            escalations.add(e);
            return CompletableFuture.completedFuture(null);
        }

        public CompletableFuture<JsonArray> commands(String server) {
            return CompletableFuture.completedFuture(new JsonArray());
        }

        public CompletableFuture<JsonObject> generic(JsonObject r) {
            return CompletableFuture.failedFuture(new IOException("no"));
        }

        public CompletableFuture<Void> result(JsonObject r) {
            return CompletableFuture.completedFuture(null);
        }

        public String describe() {
            return "fake";
        }
    }

    private WatchService service(Fake d, boolean holdOnModelCase) {
        WatchService.Hooks hooks = new WatchService.Hooks() {
            public void levelChanged(UUID id, WatchLevel before, WatchLevel after) {
            }

            public JsonArray recording(UUID id) {
                return new JsonArray();
            }

            public void command(JsonObject command) {
            }

            @Override
            public boolean held(UUID id) {
                return held.contains(id);
            }

            @Override
            public void hold(Hold hold) {
                held.add(hold.id());
                holdsMade.add(hold);
            }
        };
        return new WatchService(new WatchService.Settings("survival", d, Cadence.defaults(), Escalation.defaults(),
                false, Trip.defaults(), holdOnModelCase), dir, 10, Logger.getLogger("test"), now::get, hooks);
    }

    @Test
    void floodOverTheThresholdMakesACaseWithoutTheModelAndHolds() {
        Fake d = new Fake();
        WatchService s = service(d, true);
        UUID id = UUID.randomUUID();
        for (int i = 0; i < 160; i++) {
            now.addAndGet(300); // 160 flags in 48 s
            s.onFlag(id, "Cheater", flag(now.get(), i % 2 == 0 ? "Speed B" : "Flight A", "movement"));
            if (!held.isEmpty()) {
                break;
            }
        }
        assertEquals(1, holdsMade.size());
        Hold h = holdsMade.getFirst();
        assertTrue(h.trip());
        assertEquals(EnumSet.of(HoldKind.MOVEMENT), h.kinds());
        JsonObject threshold = d.escalations.stream().filter(e -> e.getAsJsonObject("checkpoint").has("trip"))
                .findFirst().orElseThrow();
        assertEquals("threshold", threshold.getAsJsonObject("answer").get("model").getAsString());
        assertEquals(1.0, threshold.getAsJsonObject("answer").get("real_cheat").getAsDouble(), 1e-9);
        assertTrue(threshold.getAsJsonObject("hold").get("trip").getAsBoolean());
        int before = d.checkpoints.size();
        for (int i = 0; i < 50; i++) {
            s.onFlag(id, "Cheater", flag(now.get(), "Speed B", "movement"));
        }
        assertEquals(before, d.checkpoints.size(), "a held player's flags skip the model");
    }

    @Test
    void oneNoisyCheckOrAFairPeakDoesNotTrip() {
        Fake d = new Fake();
        WatchService s = service(d, true);
        UUID a = UUID.randomUUID();
        for (int i = 0; i < 300; i++) {
            now.addAndGet(200);
            s.onFlag(a, "Jumper", flag(now.get(), "Jump A", "movement")); // one check only
        }
        UUID b = UUID.randomUUID();
        for (int i = 0; i < 90; i++) {
            now.addAndGet(500);
            s.onFlag(b, "Fair", flag(now.get(), i % 2 == 0 ? "Jump A" : "Speed B", "movement"));
        }
        assertTrue(holdsMade.isEmpty());
    }

    @Test
    void combatChecksCountFourTimes() {
        Fake d = new Fake();
        WatchService s = service(d, true);
        UUID id = UUID.randomUUID();
        for (int i = 0; i < 40; i++) {
            now.addAndGet(1000);
            s.onFlag(id, "Aura", flag(now.get(), i % 2 == 0 ? "KillAura A" : "Reach B", "combat"));
        }
        assertEquals(1, holdsMade.size());
        assertTrue(holdsMade.getFirst().has(HoldKind.COMBAT));
    }

    @Test
    void caseIdsNeverRepeatForANewWatchOfTheSamePlayer() {
        UUID id = UUID.fromString("86ba85d6-7bee-35de-a7cb-d76aa1584283");
        String first = Checkpoints.id("survival", id, 1_796_649_000_000L, 1);
        String later = Checkpoints.id("survival", id, 1_796_659_000_000L, 1);
        assertNotEquals(first, later);
        assertTrue(first.matches("survival-86ba85d6-[0-9a-z]+-1"), first);
    }

    @Test
    void aSecondHighAnswerIsEvidenceForTheOpenCase() {
        Fake d = new Fake();
        d.answer = answer(0.02, 0.95, 0.03, WatchLevel.CLOSE);
        WatchService s = service(d, false);
        UUID id = UUID.randomUUID();
        for (int round = 0; round < 3; round++) {
            for (int i = 0; i < 8; i++) {
                s.onFlag(id, "Steve", flag(now.get(), "Speed B", "movement"));
            }
            now.addAndGet(70_000);
            s.tick();
        }
        assertTrue(d.escalations.size() >= 2, "every high answer goes on: " + d.escalations.size());
        String first = d.escalations.getFirst().getAsJsonObject("checkpoint").get("id").getAsString();
        assertFalse(d.escalations.getFirst().has("follows"));
        for (JsonObject e : d.escalations.subList(1, d.escalations.size())) {
            assertEquals(first, e.get("follows").getAsString());
        }
        assertTrue(holdsMade.isEmpty(), "minigames: a model case does not hold");
    }

    @Test
    void aModelCaseHoldsOnSurvivalByKind() {
        Fake d = new Fake();
        d.answer = answer(0.02, 0.95, 0.03, WatchLevel.CLOSE);
        WatchService s = service(d, true);
        UUID id = UUID.randomUUID();
        s.onFlag(id, "Steve", flag(now.get(), "KillAura A", "combat"));
        s.onFlag(id, "Steve", flag(now.get(), "KillAura A", "combat"));
        assertEquals(1, holdsMade.size());
        assertFalse(holdsMade.getFirst().trip());
        assertEquals(EnumSet.of(HoldKind.COMBAT), holdsMade.getFirst().kinds());
    }

    @Test
    void aPlayerWhoseHoldWasLiftedIsHeldAgainOnNewEvidence() {
        Fake d = new Fake();
        d.answer = answer(0.02, 0.95, 0.03, WatchLevel.CLOSE);
        WatchService s = service(d, true);
        UUID id = UUID.randomUUID();
        s.onFlag(id, "Steve", flag(now.get(), "KillAura A", "combat"));
        s.onFlag(id, "Steve", flag(now.get(), "KillAura A", "combat"));
        assertEquals(1, holdsMade.size());
        held.remove(id); // staff lifted the hold
        now.addAndGet(60_000);
        s.onFlag(id, "Steve", flag(now.get(), "KillAura A", "combat"));
        assertEquals(2, holdsMade.size());
        JsonObject last = d.escalations.getLast();
        assertTrue(last.has("follows"));
        assertTrue(last.has("hold"));
    }

    @Test
    void kindsFollowTheChecks() {
        assertEquals(HoldKind.COMBAT, HoldKind.of("Aim C", "combat"));
        assertEquals(HoldKind.MOVEMENT, HoldKind.of("Flight B", "movement"));
        assertEquals(HoldKind.PACKET, HoldKind.of("BadPackets A", "player"));
        assertEquals(HoldKind.PACKET, HoldKind.of("Timer A", "player"));
        List<Flag> mixed = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            mixed.add(flag(i, "Speed B", "movement"));
        }
        mixed.add(flag(0, "Invalid A", "player"));
        mixed.add(flag(0, "Reach A", "combat"));
        assertEquals(EnumSet.of(HoldKind.MOVEMENT, HoldKind.COMBAT), HoldKind.from(mixed));
    }

    @Test
    void holdsSurviveARestartAndMergeKinds() {
        Path file = dir.resolve("holds.json");
        Holds a = new Holds(file, Logger.getLogger("t"));
        UUID id = UUID.randomUUID();
        a.put(new Hold(id, "Steve", "c1", EnumSet.of(HoldKind.COMBAT), true, 5));
        a.put(new Hold(id, "Steve", "c2", EnumSet.of(HoldKind.PACKET), false, 9));
        Holds b = new Holds(file, Logger.getLogger("t"));
        Hold h = b.get(id);
        assertEquals(EnumSet.of(HoldKind.COMBAT, HoldKind.PACKET), h.kinds());
        assertEquals("c1", h.caseId());
        assertTrue(h.trip());
        b.remove(id);
        assertNull(new Holds(file, Logger.getLogger("t")).get(id));
    }

    @Test
    void commandLabels() {
        assertEquals("tpa", HoldEnforcer.command("/essentials:TPA Steve"));
        assertEquals("tpaccept", HoldEnforcer.command("/tpaccept"));
        assertTrue(HoldEnforcer.TPA.contains(HoldEnforcer.command("/etpahere x")));
    }
}
