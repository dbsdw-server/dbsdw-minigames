package be.dbsdw.minigames.claims;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.bukkit.Location;

/** One chunk of one world: the unit of a claim. */
public record ChunkKey(String world, int x, int z) {
    public ChunkKey {
        Objects.requireNonNull(world, "world");
        if (world.isEmpty() || world.indexOf(':') >= 0) {
            throw new IllegalArgumentException("bad world name: " + world);
        }
    }

    public static ChunkKey of(Location location) {
        return ofBlock(location.getWorld().getName(), location.getBlockX(), location.getBlockZ());
    }

    public static ChunkKey ofBlock(String world, int blockX, int blockZ) {
        return new ChunkKey(world, blockX >> 4, blockZ >> 4);
    }

    /** The 8 chunks around this one. */
    public List<ChunkKey> neighbours8() {
        List<ChunkKey> out = new ArrayList<>(8);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx != 0 || dz != 0) {
                    out.add(new ChunkKey(world, x + dx, z + dz));
                }
            }
        }
        return out;
    }

    /** {@code world:x:z}, the form the decider and the data file use. */
    public String encode() {
        return world + ":" + x + ":" + z;
    }

    public static ChunkKey decode(String text) {
        int b = text.lastIndexOf(':');
        int a = b <= 0 ? -1 : text.lastIndexOf(':', b - 1);
        if (a <= 0) {
            throw new IllegalArgumentException("bad chunk key: " + text);
        }
        return new ChunkKey(text.substring(0, a), Integer.parseInt(text.substring(a + 1, b)),
                Integer.parseInt(text.substring(b + 1)));
    }
}
