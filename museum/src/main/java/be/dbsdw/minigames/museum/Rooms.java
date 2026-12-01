package be.dbsdw.minigames.museum;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Skull;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * The rooms in the museum dimension: where each one is, and building a room the first time it is needed (or again
 * when the build changed). Building runs on the room's own region thread after its chunks are loaded.
 */
final class Rooms {
    private final Plugin plugin;
    private final World world;
    private final RoomTemplate template;
    private final RoomStore store;
    private final RoomIndex index;
    private final Display display;
    private final Map<Integer, CompletableFuture<Integer>> building = new ConcurrentHashMap<>();
    private volatile BlockData[] palette;

    Rooms(Plugin plugin, World world, RoomTemplate template, RoomStore store, RoomIndex index, Display display) {
        this.plugin = plugin;
        this.world = world;
        this.template = template;
        this.store = store;
        this.index = index;
        this.display = display;
    }

    World world() {
        return world;
    }

    RoomTemplate template() {
        return template;
    }

    int originY() {
        return 63 - template.floor;
    }

    int[] origin(int room) {
        return new int[] {RoomGrid.x(room), originY(), RoomGrid.z(room)};
    }

    Location spawn(int room) {
        int[] o = origin(room);
        double[] s = template.spawn;
        return new Location(world, o[0] + s[0], o[1] + s[1], o[2] + s[2], (float) s[3], 0f);
    }

    boolean isMuseum(World w) {
        return world.equals(w);
    }

    /** The room at this place in the museum dimension, or -1. */
    int roomAt(Location loc) {
        if (!isMuseum(loc.getWorld())) {
            return -1;
        }
        return RoomGrid.roomAt(loc.getBlockX(), loc.getBlockZ());
    }

    /** Room coordinates of a block in room {@code room}, or null outside the room's build. */
    int[] local(int room, int x, int y, int z) {
        int[] o = origin(room);
        int lx = x - o[0];
        int ly = y - o[1];
        int lz = z - o[2];
        if (lx < 0 || ly < 0 || lz < 0 || lx >= template.sx || ly >= template.sy || lz >= template.sz) {
            return null;
        }
        return new int[] {lx, ly, lz};
    }

    /** The owner's room: number handed out, built (or rebuilt) when needed. Completes on the room's region thread. */
    CompletableFuture<Integer> prepare(UUID owner, String name) {
        int room = index.assign(owner, name);
        RoomData data = store.get(owner);
        if (data.room() != room) {
            data.room(room);
            store.saveQuietly(owner);
        }
        if (data.builtVersion() == template.version()) {
            return CompletableFuture.completedFuture(room);
        }
        CompletableFuture<Integer> future = building.computeIfAbsent(room, r -> build(owner, r));
        future.whenComplete((r, t) -> building.remove(room, future));
        return future;
    }

    /** Builds the room again at the next visit. */
    void markForRebuild(UUID owner) {
        store.get(owner).builtVersion(0);
        store.saveQuietly(owner);
    }

    private CompletableFuture<Integer> build(UUID owner, int room) {
        int[] o = origin(room);
        List<CompletableFuture<Chunk>> loads = new ArrayList<>();
        for (int cx = o[0] >> 4; cx <= (o[0] + template.sx - 1) >> 4; cx++) {
            for (int cz = o[2] >> 4; cz <= (o[2] + template.sz - 1) >> 4; cz++) {
                loads.add(world.getChunkAtAsync(cx, cz));
            }
        }
        CompletableFuture<Integer> result = new CompletableFuture<>();
        CompletableFuture.allOf(loads.toArray(CompletableFuture[]::new)).whenComplete((v, t) -> {
            if (t != null) {
                result.completeExceptionally(t);
                return;
            }
            Bukkit.getRegionScheduler().run(plugin, world, o[0] >> 4, o[2] >> 4, task -> {
                try {
                    RoomData data = store.get(owner);
                    long start = System.nanoTime();
                    place(room, o, data.builtVersion() != 0);
                    head(owner, o);
                    display.spawnAll(room);
                    data.builtVersion(template.version());
                    store.saveQuietly(owner);
                    plugin.getLogger().info("Built museum room " + room + " of " + index.name(owner) + " in "
                            + (System.nanoTime() - start) / 1_000_000 + " ms");
                    result.complete(room);
                } catch (RuntimeException e) {
                    plugin.getLogger().log(Level.SEVERE, "building museum room " + room + " failed", e);
                    result.completeExceptionally(e);
                }
            });
        });
        return result;
    }

    private BlockData[] palette() {
        BlockData[] p = palette;
        if (p == null) {
            p = new BlockData[template.palette.size()];
            for (int i = 0; i < p.length; i++) {
                try {
                    p[i] = Bukkit.createBlockData(template.palette.get(i).data());
                } catch (IllegalArgumentException e) {
                    plugin.getLogger().warning("room.txt: unknown block " + template.palette.get(i).data());
                }
            }
            palette = p;
        }
        return p;
    }

    private void place(int room, int[] o, boolean rebuild) {
        BlockData[] p = palette();
        if (rebuild) {
            clear(room, o);
        }
        for (int pass = 0; pass < 2; pass++) {
            for (RoomTemplate.Run run : template.runs) {
                BlockData data = p[run.state()];
                if (data == null || template.palette.get(run.state()).late() != (pass == 1)) {
                    continue;
                }
                for (int i = 0; i < run.length(); i++) {
                    world.getBlockAt(o[0] + run.x() + i, o[1] + run.y(), o[2] + run.z()).setBlockData(data, false);
                }
            }
        }
    }

    /** Before a rebuild: the room's own entities go, and every block the new build does not have becomes air. */
    private void clear(int room, int[] o) {
        for (int cx = o[0] >> 4; cx <= (o[0] + template.sx - 1) >> 4; cx++) {
            for (int cz = o[2] >> 4; cz <= (o[2] + template.sz - 1) >> 4; cz++) {
                for (Entity entity : world.getChunkAt(cx, cz).getEntities()) {
                    Integer tag = entity.getPersistentDataContainer().get(Display.ROOM, PersistentDataType.INTEGER);
                    if (tag != null && tag == room) {
                        entity.remove();
                    }
                }
            }
        }
        Set<Integer> filled = new HashSet<>();
        for (RoomTemplate.Run run : template.runs) {
            for (int i = 0; i < run.length(); i++) {
                filled.add(ExhibitBook.key(run.x() + i, run.y(), run.z()));
            }
        }
        for (int x = 0; x < template.sx; x++) {
            for (int y = 0; y < template.sy; y++) {
                for (int z = 0; z < template.sz; z++) {
                    if (!filled.contains(ExhibitBook.key(x, y, z))) {
                        Block block = world.getBlockAt(o[0] + x, o[1] + y, o[2] + z);
                        if (!block.getType().isAir()) {
                            block.setType(Material.AIR, false);
                        }
                    }
                }
            }
        }
    }

    /** The owner's head above the exit portal. */
    private void head(UUID owner, int[] o) {
        int[] h = template.head;
        Block block = world.getBlockAt(o[0] + h[0], o[1] + h[1], o[2] + h[2]);
        if (block.getState() instanceof Skull skull) {
            skull.setProfile(ResolvableProfile.resolvableProfile(Bukkit.createProfile(owner, index.name(owner))));
            skull.update(true, false);
        }
    }
}
