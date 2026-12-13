package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class PricingTest {
    private final Pricing pricing = new Pricing(2, 500, 1.5);

    @Test
    void firstTwoChunksFree() {
        assertEquals(0, pricing.priceOfChunk(0));
        assertEquals(0, pricing.priceOfChunk(1));
    }

    @Test
    void thenTimesOnePointFive() {
        assertEquals(500, pricing.priceOfChunk(2));
        assertEquals(750, pricing.priceOfChunk(3));
        assertEquals(1125, pricing.priceOfChunk(4));
        assertEquals(1688, pricing.priceOfChunk(5));
    }

    @Test
    void sumOfSeveral() {
        assertEquals(500 + 750 + 1125, pricing.priceOf(1, 4));
        assertEquals(0, pricing.priceOf(0, 2));
        assertEquals(0, pricing.priceOf(3, 0));
    }

    @Test
    void negativeInputsRefused() {
        assertThrows(IllegalArgumentException.class, () -> pricing.priceOfChunk(-1));
        assertThrows(IllegalArgumentException.class, () -> pricing.priceOf(0, -1));
    }

    @Test
    void hugeCountsStayFinite() {
        double p = pricing.priceOfChunk(5000);
        assertEquals(Double.MAX_VALUE, p);
    }

    @Test
    void chunkKeyOfNegativeBlock() {
        assertEquals(new ChunkKey("world", -1, -1), ChunkKey.ofBlock("world", -1, -16));
        assertEquals(new ChunkKey("world", 0, -2), ChunkKey.ofBlock("world", 15, -17));
    }

    @Test
    void chunkKeyRoundTrip() {
        ChunkKey k = new ChunkKey("world_nether", -3, 7);
        assertEquals(k, ChunkKey.decode(k.encode()));
        assertEquals("world_nether:-3:7", k.encode());
    }

    @Test
    void chunkKeyNeighbours() {
        assertEquals(8, new ChunkKey("world", 0, 0).neighbours8().size());
    }

    @Test
    void ownerIds() {
        var id = java.util.UUID.fromString("00000000-0000-0000-0000-000000000001");
        assertEquals("team:" + id, OwnerId.team(id).id());
        assertEquals(true, OwnerId.team(id).isTeam());
        assertEquals(false, OwnerId.player(id).isTeam());
        assertEquals(id, OwnerId.player(id).uuid());
        assertEquals(OwnerId.team(id), OwnerId.parse("team:" + id));
        assertThrows(IllegalArgumentException.class, () -> OwnerId.parse("bogus"));
    }
}
