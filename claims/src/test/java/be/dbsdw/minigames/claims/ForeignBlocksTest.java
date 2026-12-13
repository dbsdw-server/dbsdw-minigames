package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.claims.ForeignBlocks.ChunkData;
import be.dbsdw.minigames.claims.ForeignBlocks.Lookup;
import be.dbsdw.minigames.claims.ForeignBlocks.Marker;
import be.dbsdw.minigames.claims.RaidRules.Placed;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class ForeignBlocksTest {
    final UUID stranger = UUID.randomUUID();
    final List<String> asked = new ArrayList<>();

    ForeignBlocks with(CompletableFuture<ChunkData> answer) {
        return new ForeignBlocks((w, cx, cz) -> {
            asked.add(w + ":" + cx + ":" + cz);
            return answer;
        }, OwnerId::player);
    }

    @Test
    void unknownWhileDeciderDown() {
        ForeignBlocks fb = with(CompletableFuture.failedFuture(new java.io.IOException("down")));
        Lookup l = fb.lookup("world", 5, 64, 5, null, null, 1000);
        assertFalse(l.known());
        // after the failure: still unknown, never "natural", and not asked again within the back-off
        Lookup again = fb.lookup("world", 5, 64, 5, null, null, 2000);
        assertFalse(again.known());
        assertEquals(1, asked.size());
        fb.lookup("world", 5, 64, 5, null, null, 1000 + ForeignBlocks.RETRY_MS);
        assertEquals(2, asked.size());
    }

    @Test
    void unknownUntilAnswered() {
        CompletableFuture<ChunkData> pending = new CompletableFuture<>();
        ForeignBlocks fb = with(pending);
        assertFalse(fb.lookup("world", 5, 64, 5, null, null, 0).known());
        pending.complete(new ChunkData(Map.of(), false, List.of()));
        Lookup l = fb.lookup("world", 5, 64, 5, null, null, 1);
        assertTrue(l.known());
        assertNull(l.placed());
    }

    @Test
    void freshBeatsDecider() {
        ForeignBlocks fb = with(new CompletableFuture<>());
        Placed fresh = new Placed(stranger, 10);
        Lookup l = fb.lookup("world", 5, 64, 5, null, fresh, 20);
        assertTrue(l.known());
        assertEquals(fresh, l.placed());
        assertTrue(asked.isEmpty());
    }

    @Test
    void markerWithin8MakesBaseBlock() {
        long pos = PlacementTracker.pack(5, 64, 5);
        ChunkData data = new ChunkData(Map.of(pos, new Placed(stranger, 1)), false,
                List.of(new Marker(PlacementTracker.pack(13, 60, 5), stranger)));
        ForeignBlocks fb = with(CompletableFuture.completedFuture(data));
        Lookup l = fb.lookup("world", 5, 64, 5, null, null, 5);
        assertTrue(l.known());
        assertTrue(l.baseBlock());
        ChunkData far = new ChunkData(Map.of(pos, new Placed(stranger, 1)), false,
                List.of(new Marker(PlacementTracker.pack(14, 64, 5), stranger)));
        ForeignBlocks fb2 = with(CompletableFuture.completedFuture(far));
        assertFalse(fb2.lookup("world", 5, 64, 5, null, null, 5).baseBlock());
    }

    @Test
    void markerOfAnotherOwnerDoesNotCount() {
        long pos = PlacementTracker.pack(5, 64, 5);
        ChunkData data = new ChunkData(Map.of(pos, new Placed(stranger, 1)), false,
                List.of(new Marker(PlacementTracker.pack(6, 64, 5), UUID.randomUUID())));
        assertFalse(with(CompletableFuture.completedFuture(data)).lookup("world", 5, 64, 5, null, null, 5).baseBlock());
    }

    @Test
    void detectedBaseChunkMakesBaseBlock() {
        long pos = PlacementTracker.pack(5, 64, 5);
        ChunkData data = new ChunkData(Map.of(pos, new Placed(stranger, 1)), true, List.of());
        assertTrue(with(CompletableFuture.completedFuture(data)).lookup("world", 5, 64, 5, null, null, 5).baseBlock());
    }

    @Test
    void tileOwnerWins() {
        Placed tile = new Placed(stranger, 3);
        Lookup l = with(new CompletableFuture<>()).lookup("world", 5, 64, 5, tile, null, 5);
        assertTrue(l.known());
        assertEquals(tile, l.placed());
    }

    @Test
    void invalidateRefetches() {
        ForeignBlocks fb = with(CompletableFuture.completedFuture(new ChunkData(Map.of(), false, List.of())));
        fb.lookup("world", 0, 64, 0, null, null, 0);
        fb.invalidateAll();
        fb.lookup("world", 0, 64, 0, null, null, 1);
        assertEquals(2, asked.size());
    }
}
