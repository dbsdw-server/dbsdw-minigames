package be.dbsdw.minigames.museum;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModelTest {
    static ExhibitBook book() throws IOException, InvalidConfigurationException {
        try (InputStream in = ModelTest.class.getResourceAsStream("/exhibits.yml")) {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.options().pathSeparator('/');
            yaml.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            return ExhibitBook.load(yaml);
        }
    }

    @Test
    void gridKeepsRoomsInTheirOwnRegionSection() {
        assertEquals(96, RoomGrid.x(0));
        assertEquals(96, RoomGrid.z(0));
        assertEquals(63 * 256 + 96, RoomGrid.x(63));
        assertEquals(96, RoomGrid.x(64));
        assertEquals(256 + 96, RoomGrid.z(64));
        for (int room : new int[] {0, 1, 63, 64, 200}) {
            assertEquals(room, RoomGrid.roomAt(RoomGrid.x(room), RoomGrid.z(room)));
            // the far corner of the 61-block build is still in the same 256-block cell
            assertEquals(room, RoomGrid.roomAt(RoomGrid.x(room) + 60, RoomGrid.z(room) + 60));
        }
        assertEquals(-1, RoomGrid.roomAt(-5, 10));
    }

    @Test
    void acceptsRules() {
        assertTrue(Accepts.matches("item:TOTEM_OF_UNDYING", "TOTEM_OF_UNDYING"));
        assertFalse(Accepts.matches("item:TOTEM_OF_UNDYING", "DIAMOND"));
        assertTrue(Accepts.matches("item:COPPER_BLOCK,WAXED_COPPER_BLOCK", "WAXED_COPPER_BLOCK"));
        assertTrue(Accepts.matches("suffix:_AXE", "NETHERITE_AXE"));
        assertFalse(Accepts.matches("suffix:_AXE", "NETHERITE_PICKAXE"));
        assertTrue(Accepts.matches("slot:head", "TURTLE_HELMET"));
        assertTrue(Accepts.matches("slot:head", "DRAGON_HEAD"));
        assertTrue(Accepts.matches("slot:chest", "ELYTRA"));
        assertFalse(Accepts.matches("slot:chest", "DIAMOND_LEGGINGS"));
        assertTrue(Accepts.matches("tool", "MACE"));
        assertTrue(Accepts.matches("tool", "DIAMOND_SHOVEL"));
        assertFalse(Accepts.matches("tool", "SHULKER_BOX"));
        assertEquals("TOTEM_OF_UNDYING", Accepts.firstItem("item:TOTEM_OF_UNDYING"));
        assertNull(Accepts.firstItem("tool"));
    }

    @Test
    void roomDataDonateAndTakeOnce() {
        RoomData data = new RoomData();
        byte[] item = {1, 2, 3};
        assertTrue(data.donate("rarities.totem_of_undying", item, 5L));
        assertFalse(data.donate("rarities.totem_of_undying", new byte[] {9}, 6L), "a filled exhibit takes nothing");
        assertArrayEquals(item, data.take("rarities.totem_of_undying"));
        assertNull(data.take("rarities.totem_of_undying"), "a second take gets nothing");
    }

    @Test
    void exhibitsLoadWithUniqueClickBlocks() throws Exception {
        ExhibitBook book = book();
        assertEquals(List.of(), book.problems());
        assertEquals(112, book.all().size());
        assertEquals(4, book.stands().size());
        book.stands().values().forEach(slots -> assertEquals(6, slots.size()));
        Set<Integer> seen = new HashSet<>();
        for (Exhibit e : book.all()) {
            if (e.kind() == Exhibit.Kind.STAND) {
                continue;
            }
            assertTrue(seen.add(ExhibitBook.key(e.pos()[0], e.pos()[1], e.pos()[2])), "two exhibits at " + e.id());
            assertEquals(e, book.atBlock(e.pos()[0], e.pos()[1], e.pos()[2]));
            for (int[] hit : e.hits()) {
                assertEquals(e, book.atBlock(hit[0], hit[1], hit[2]), "hit of " + e.id());
            }
        }
        Exhibit totem = book.get("rarities.totem_of_undying");
        assertNotNull(totem);
        assertEquals("up", totem.facing());
        RoomData data = new RoomData();
        data.donate(totem.id(), new byte[] {1}, 0L);
        data.donate("armoury.stand1.head", new byte[] {1}, 0L);
        data.donate("gone.from.the.book", new byte[] {1}, 0L);
        assertEquals(totem.points() + 3, data.score(book));
        assertEquals(2, data.filled(book));
    }

    @Test
    void roomTemplateParses() throws IOException {
        RoomTemplate t;
        try (InputStream in = ModelTest.class.getResourceAsStream("/room.txt")) {
            t = RoomTemplate.load(in);
        }
        assertEquals(61, t.sx);
        assertEquals(61, t.sz);
        assertTrue(t.blockCount() > 30000);
        assertTrue(t.version() != 0);
        assertTrue(t.palette.stream().allMatch(s -> s != null && s.data().startsWith("minecraft:")));
        assertTrue(t.runs.stream().allMatch(r -> r.state() < t.palette.size()));
    }

    @Test
    void storeRoundTrip(@TempDir Path dir) throws IOException {
        UUID id = UUID.randomUUID();
        RoomStore store = new RoomStore(dir.toFile(), Logger.getLogger("test"));
        RoomData data = store.get(id);
        data.room(7);
        data.builtVersion(42);
        data.back(new RoomData.Return("minecraft:overworld", 1.5, 64, -3, 90f, 10f));
        byte[] item = {10, 20, 30, 40};
        data.donate("rarities.mace", item, 1234L);
        store.save(id);
        assertTrue(Files.exists(dir.resolve("rooms").resolve(id + ".yml")));
        RoomData again = new RoomStore(dir.toFile(), Logger.getLogger("test")).get(id);
        assertEquals(7, again.room());
        assertEquals(42, again.builtVersion());
        assertEquals("minecraft:overworld", again.back().world());
        assertEquals(-3, again.back().z());
        assertArrayEquals(item, again.get("rarities.mace").item());
        assertEquals(1234L, again.get("rarities.mace").time());
    }

    @Test
    void indexHandsOutRoomsInOrder(@TempDir Path dir) {
        RoomIndex index = new RoomIndex(dir.toFile(), Logger.getLogger("test"));
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        assertEquals(0, index.assign(a, "Alice"));
        assertEquals(1, index.assign(b, "Bob"));
        assertEquals(0, index.assign(a, "Alice"));
        index.score(b, 50, 3);
        RoomIndex again = new RoomIndex(dir.toFile(), Logger.getLogger("test"));
        assertEquals(b, again.byName("bob"));
        assertEquals(a, again.ownerOf(0));
        assertEquals("Bob", again.ranked().getFirst().name());
        assertEquals(2, again.assign(UUID.randomUUID(), "Cid"));
    }
}
