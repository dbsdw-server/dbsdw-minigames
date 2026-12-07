package be.dbsdw.minigames.watch;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Bukkit;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Takes the block snapshot of an escalated case. On the player's region thread it only copies the loaded chunks
 * that this region owns ({@link ChunkSnapshot}s, cheap); reading and encoding the blocks happens on the async
 * scheduler. Chunks owned by another region or not loaded become "unknown" in the snapshot.
 */
final class BlockCapture {
    private final Plugin plugin;

    BlockCapture(Plugin plugin) {
        this.plugin = plugin;
    }

    /** The snapshot around the player and the recording, or null when the player is offline. Never throws. */
    CompletableFuture<JsonObject> capture(UUID id, JsonArray rows) {
        CompletableFuture<JsonObject> result = new CompletableFuture<>();
        Player player = Bukkit.getPlayer(id);
        if (player == null) {
            result.complete(null);
            return result;
        }
        boolean scheduled = player.getScheduler().run(plugin, task -> {
            try {
                Location at = player.getLocation();
                World world = at.getWorld();
                BlockSnapshot.Box box = BlockSnapshot.Box.around(rows, at.getX(), at.getY(), at.getZ(),
                        world.getMinHeight(), world.getMaxHeight() - 1);
                Map<Long, ChunkSnapshot> chunks = new HashMap<>();
                for (int cx = box.minX() >> 4; cx <= box.maxX() >> 4; cx++) {
                    for (int cz = box.minZ() >> 4; cz <= box.maxZ() >> 4; cz++) {
                        if (world.isChunkLoaded(cx, cz) && Bukkit.isOwnedByCurrentRegion(world, cx, cz)) {
                            chunks.put(key(cx, cz), world.getChunkAt(cx, cz).getChunkSnapshot());
                        }
                    }
                }
                String worldName = world.getName();
                Bukkit.getAsyncScheduler().runNow(plugin, t -> {
                    try {
                        JsonObject blocks = BlockSnapshot.encode(box, (x, y, z) -> {
                            ChunkSnapshot c = chunks.get(key(x >> 4, z >> 4));
                            return c == null ? null : c.getBlockData(x & 15, y, z & 15).getAsString(true);
                        });
                        blocks.addProperty("world", worldName);
                        result.complete(blocks);
                    } catch (RuntimeException e) {
                        plugin.getLogger().warning("Cannot encode the block snapshot: " + e);
                        result.complete(null);
                    }
                });
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Cannot take the block snapshot: " + e);
                result.complete(null);
            }
        }, () -> result.complete(null)) != null;
        if (!scheduled) {
            result.complete(null);
        }
        return result;
    }

    private static long key(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xffffffffL);
    }
}
