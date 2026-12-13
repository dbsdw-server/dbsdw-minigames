package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RegionsTest {
    @TempDir
    Path dir;

    @Test
    void readsCuboidAndPolygonSkipsGlobal() throws Exception {
        Path w = dir.resolve("worlds/world");
        Files.createDirectories(w);
        Files.writeString(w.resolve("regions.yml"), """
                regions:
                  __global__:
                    type: global
                    flags: {}
                  spawn:
                    type: cuboid
                    min: {x: -40.0, y: -64.0, z: -30.0}
                    max: {x: 40.0, y: 320.0, z: 30.0}
                    flags: {entry: deny, pvp: deny}
                  museum:
                    type: poly2d
                    min-y: 0
                    max-y: 100
                    points:
                    - {x: 100, z: 100}
                    - {x: 140, z: 100}
                    - {x: 120, z: 150}
                    flags: {}
                """);
        Regions r = Regions.load(dir, Set.of("world", "world_nether"));
        assertEquals(2, r.all().size());
        assertTrue(r.entryDenied("world", 0, 0));
        assertFalse(r.entryDenied("world", 120, 120));
        // spawn covers chunks -3..2 in x; one chunk margin
        assertTrue(r.near(new ChunkKey("world", 3, 0), 1));
        assertFalse(r.near(new ChunkKey("world", 4, 0), 1));
        assertTrue(r.near(new ChunkKey("world", 7, 7), 0), "museum bounding box");
        assertFalse(r.near(new ChunkKey("world_nether", 0, 0), 1));
    }

    @Test
    void missingFolderIsEmpty() {
        assertEquals(0, Regions.load(dir.resolve("nope"), Set.of("world")).all().size());
    }
}
