package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OfferServiceTest {
    private final Pricing pricing = new Pricing(2, 500, 1.5);

    @Test
    void bedrockGetsChatOffer() {
        assertTrue(ClaimDialogs.useDialogs(UUID.fromString("5c6b2e4a-1111-4222-8333-944455556666"), false));
        assertFalse(ClaimDialogs.useDialogs(UUID.fromString("00000000-0000-0000-0009-01f2a3b4c5d6"), false));
        assertFalse(ClaimDialogs.useDialogs(UUID.fromString("5c6b2e4a-1111-4222-8333-944455556666"), true));
    }

    @Test
    void affordableCountsCheapestFirst() {
        // 2 free, then 500, 750, 1125
        assertEquals(2, OfferService.affordable(pricing, 0, 5, 0));
        assertEquals(3, OfferService.affordable(pricing, 0, 5, 500));
        assertEquals(4, OfferService.affordable(pricing, 0, 5, 1250));
        assertEquals(4, OfferService.affordable(pricing, 0, 5, 2374));
        assertEquals(5, OfferService.affordable(pricing, 0, 5, 2375));
        assertEquals(0, OfferService.affordable(pricing, 2, 3, 499));
        assertEquals(1, OfferService.affordable(pricing, 3, 1, 750));
    }

    @Test
    void foreignBlocksCountEveryoneOutsideTheTeam() {
        UUID me = UUID.fromString("11111111-1111-4111-8111-111111111111");
        UUID mate = UUID.fromString("22222222-2222-4222-8222-222222222222");
        UUID stranger = UUID.fromString("33333333-3333-4333-8333-333333333333");
        OwnerId team = OwnerId.team(UUID.fromString("44444444-4444-4444-8444-444444444444"));
        java.util.function.Function<UUID, OwnerId> ownerOf = u -> u.equals(stranger) ? OwnerId.player(stranger) : team;
        var known = new java.util.HashMap<Long, RaidRules.Placed>();
        known.put(1L, new RaidRules.Placed(me, 1));
        known.put(2L, new RaidRules.Placed(mate, 1));
        known.put(3L, new RaidRules.Placed(stranger, 1));
        known.put(4L, new RaidRules.Placed(stranger, 1));
        var fresh = new java.util.HashMap<Long, RaidRules.Placed>();
        fresh.put(5L, new RaidRules.Placed(stranger, 2));
        // a fresh placement replaces what CoreProtect knew of the same spot
        fresh.put(3L, new RaidRules.Placed(me, 2));
        assertEquals(2, OfferService.foreignCount(known, fresh, team, ownerOf));
        assertEquals(2, OfferService.foreignCount(known, java.util.Map.of(), team, ownerOf));
        assertEquals(0, OfferService.foreignCount(java.util.Map.of(), java.util.Map.of(), team, ownerOf));
    }

    @Test
    void onlyClaimsCommandsAccepted() {
        assertTrue(OfferService.ours(obj("{\"type\":\"claims.suggest\"}")));
        assertTrue(OfferService.ours(obj("{\"type\":\"claims.offer\"}")));
        assertFalse(OfferService.ours(obj("{\"type\":\"watch.ban\"}")));
        assertFalse(OfferService.ours(obj("{\"kind\":\"claims.offer\"}")));
    }

    @Test
    void worldLabels() {
        assertEquals("Overworld", OfferService.worldLabel("world"));
        assertEquals("Nether", OfferService.worldLabel("world_nether"));
        assertEquals("End", OfferService.worldLabel("world_the_end"));
    }

    @Test
    void parsesDeciderChunk() {
        UUID a = UUID.randomUUID();
        ForeignBlocks.ChunkData d = ClaimsPlugin.parseChunk(obj("{\"blocks\":[[34084858593350,\"" + a + "\",1700000000000]],"
                + "\"base\":true,\"markers\":[[-274877882432,\"" + a + "\"]]}"));
        assertTrue(d.base());
        assertEquals(new RaidRules.Placed(a, 1700000000000L), d.blocks().get(PlacementTracker.pack(123, 70, -456)));
        assertEquals(PlacementTracker.pack(-1, -64, 5), d.markers().get(0).pos());
        ForeignBlocks.ChunkData empty = ClaimsPlugin.parseChunk(obj("{}"));
        assertFalse(empty.base());
        assertTrue(empty.blocks().isEmpty());
    }

    @Test
    void durations() {
        assertEquals("0s", ClaimCommand.duration(-5));
        assertEquals("30s", ClaimCommand.duration(29_500));
        assertEquals("4m", ClaimCommand.duration(4 * 60_000));
        assertEquals("5h 10m", ClaimCommand.duration((5 * 60 + 10) * 60_000L));
        assertEquals("2d 3h", ClaimCommand.duration((2 * 24 + 3) * 3_600_000L));
        assertEquals("status.unclaiming", ClaimCommand.statusKey(Status.UNCLAIMING));
    }

    private static JsonObject obj(String s) {
        return JsonParser.parseString(s).getAsJsonObject();
    }
}
