package be.dbsdw.minigames.claims;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;

/**
 * Chunk snapshots for {@link EscapeSearch}: each chunk is loaded on its own region (Folia), never generated, and the
 * search runs off-thread on the snapshots. Used by {@code /claim escape} and by staff teleports from the staff site.
 */
final class SafeSpots {
    static final Set<Material> HAZARDS = Set.of(Material.LAVA, Material.FIRE, Material.SOUL_FIRE,
            Material.MAGMA_BLOCK, Material.CACTUS, Material.POWDER_SNOW, Material.SWEET_BERRY_BUSH, Material.WITHER_ROSE,
            Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.POINTED_DRIPSTONE);

    /** Whether a column may be used beyond its chunk being loaded (claims, regions). */
    interface Columns {
        boolean blocked(int x, int z);
    }

    private SafeSpots() {}

    static long key(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xffffffffL);
    }

    /** Snapshots of the chunks within r chunks of (cx0, cz0); chunks that were never generated are left out. */
    static CompletableFuture<Map<Long, ChunkSnapshot>> snapshots(Plugin plugin, World w, int cx0, int cz0, int r) {
        Map<Long, ChunkSnapshot> snaps = new ConcurrentHashMap<>();
        List<CompletableFuture<Void>> all = new ArrayList<>();
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                int cx = cx0 + dx;
                int cz = cz0 + dz;
                CompletableFuture<Void> f = new CompletableFuture<>();
                all.add(f);
                plugin.getServer().getRegionScheduler().run(plugin, w, cx, cz, t ->
                        w.getChunkAtAsync(cx, cz, false).thenAccept((Chunk ch) -> {
                            if (ch != null) {
                                snaps.put(key(cx, cz), ch.getChunkSnapshot(true, false, false));
                            }
                            f.complete(null);
                        }).exceptionally(ex -> {
                            f.complete(null);
                            return null;
                        }));
            }
        }
        return CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).thenApply(v -> snaps);
    }

    /** The probe over snapshots: a column outside them is blocked, and so is one the caller blocks. */
    static EscapeSearch.Probe probe(Map<Long, ChunkSnapshot> snaps, Columns columns) {
        return new EscapeSearch.Probe() {
            private Material type(int x, int y, int z) {
                ChunkSnapshot s = snaps.get(key(x >> 4, z >> 4));
                return s == null ? Material.BEDROCK : s.getBlockType(x & 15, y, z & 15);
            }

            @Override
            public boolean solid(int x, int y, int z) {
                return type(x, y, z).isSolid();
            }

            @Override
            public boolean air(int x, int y, int z) {
                Material m = type(x, y, z);
                return !m.isSolid() && m != Material.WATER && m != Material.LAVA && !HAZARDS.contains(m);
            }

            @Override
            public boolean hazard(int x, int y, int z) {
                return HAZARDS.contains(type(x, y, z));
            }

            @Override
            public boolean blocked(int x, int z) {
                return !snaps.containsKey(key(x >> 4, z >> 4)) || columns.blocked(x, z);
            }
        };
    }
}
