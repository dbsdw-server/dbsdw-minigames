package be.dbsdw.minigames.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

class BlockSnapshotTest {
    private static JsonArray path(double... xyz) {
        JsonArray rows = new JsonArray();
        for (int i = 0; i + 2 < xyz.length; i += 3) {
            JsonArray r = new JsonArray();
            r.add(i);
            r.add(xyz[i]);
            r.add(xyz[i + 1]);
            r.add(xyz[i + 2]);
            rows.add(r);
        }
        return rows;
    }

    @Test
    void aStandingPlayerGetsTheMinimumBoxAroundThem() {
        BlockSnapshot.Box b = BlockSnapshot.Box.around(new JsonArray(), 10.5, 64, -3.5, -64, 319);
        assertEquals(BlockSnapshot.MIN, b.sizeX());
        assertEquals(BlockSnapshot.MIN, b.sizeZ());
        assertEquals(BlockSnapshot.MIN, b.sizeY());
        assertTrue(b.minX() <= 10 - 16 && b.maxX() >= 10 + 16);
        assertTrue(b.minZ() <= -4 - 16 && b.maxZ() >= -4 + 16);
    }

    @Test
    void aPathIsCoveredWithAMargin() {
        BlockSnapshot.Box b = BlockSnapshot.Box.around(path(0, 64, 0, 30, 64, 0), 30, 64, 0, -64, 319);
        assertTrue(b.minX() <= -BlockSnapshot.MARGIN);
        assertTrue(b.maxX() >= 30 + BlockSnapshot.MARGIN);
    }

    @Test
    void aLongPathIsCappedAroundItsMiddle() {
        BlockSnapshot.Box b = BlockSnapshot.Box.around(path(0, 64, 0, 100, 64, 0, 101, 64, 0, 102, 64, 0, 500, 64, 0),
                500, 64, 0, -64, 319);
        assertEquals(BlockSnapshot.MAX_XZ, b.sizeX());
        assertTrue(b.minX() <= 101 && b.maxX() >= 101, "centred on the median, not the teleport");
    }

    @Test
    void theBoxStaysInsideTheBuildHeight() {
        BlockSnapshot.Box b = BlockSnapshot.Box.around(new JsonArray(), 0, 315, 0, -64, 319);
        assertEquals(319, b.maxY());
        BlockSnapshot.Box low = BlockSnapshot.Box.around(new JsonArray(), 0, -62, 0, -64, 319);
        assertEquals(-64, low.minY());
    }

    @Test
    void encodeUsesAPaletteAndRunLengths() {
        BlockSnapshot.Box b = new BlockSnapshot.Box(0, 0, 0, 2, 2, 2);
        JsonObject o = BlockSnapshot.encode(b, (x, y, z) -> y == 0 ? "minecraft:stone"
                : x == 1 && z == 1 ? null : "minecraft:cave_air");
        assertEquals("[\"air\",\"?\",\"stone\"]", o.getAsJsonArray("palette").toString());
        // y=0: four stone; y=1: three air then one unknown (x=1, z=1 comes last in x-fastest order)
        assertEquals("[2,4,0,3,1,1]", o.getAsJsonArray("rle").toString());
        assertEquals("[0,0,0]", o.getAsJsonArray("origin").toString());
        assertEquals("[2,2,2]", o.getAsJsonArray("size").toString());
    }

    @Test
    void blockStatesKeepTheirProperties() {
        BlockSnapshot.Box b = new BlockSnapshot.Box(5, 5, 5, 1, 1, 1);
        JsonObject o = BlockSnapshot.encode(b, (x, y, z) -> "minecraft:oak_slab[type=top]");
        assertEquals("oak_slab[type=top]", o.getAsJsonArray("palette").get(2).getAsString());
    }
}
