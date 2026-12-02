package be.dbsdw.minigames.bridge.gate;

import java.util.function.Predicate;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Where a held player has to stay: a box in a world, or (when the config has no usable box) everything within
 * {@link #FALLBACK_RADIUS} blocks around the world's spawn.
 */
public final class HoldArea {
    /** The radius used when there is no usable {@code spawn-box}. */
    public static final int FALLBACK_RADIUS = 20;

    /** The area from the config; {@code problem} says why the fallback was used (null: the box is fine). */
    public record Parsed(HoldArea area, String problem) {}

    private final String world;
    private final int minX;
    private final int minY;
    private final int minZ;
    private final int maxX;
    private final int maxY;
    private final int maxZ;

    private HoldArea(String world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        this.world = world;
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
    }

    /** Every block between the two corners, in any order. */
    public static HoldArea box(String world, int x1, int y1, int z1, int x2, int y2, int z2) {
        return new HoldArea(world, Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2));
    }

    /** Within {@link #FALLBACK_RADIUS} blocks (sideways, any height) of the spawn of the player's world. */
    public static HoldArea aroundSpawn() {
        return new HoldArea(null, 0, 0, 0, 0, 0, 0);
    }

    /**
     * Reads {@code spawn-box}: {@code world}, {@code min.x/y/z} and {@code max.x/y/z}. There is no default world.
     * Anything missing, or a world that is not loaded, gives the fallback with the reason.
     */
    public static Parsed parse(ConfigurationSection box, Predicate<String> worldKnown) {
        if (box == null || box.getString("world", "").isBlank()) {
            return new Parsed(aroundSpawn(), "spawn-box.world is not set");
        }
        String world = box.getString("world").strip();
        if (!worldKnown.test(world)) {
            return new Parsed(aroundSpawn(), "spawn-box.world \"" + world + "\" is not a loaded world");
        }
        for (String corner : new String[] {"min", "max"}) {
            for (String axis : new String[] {"x", "y", "z"}) {
                if (!box.isSet(corner + "." + axis)) {
                    return new Parsed(aroundSpawn(), "spawn-box." + corner + "." + axis + " is not set");
                }
            }
        }
        return new Parsed(box(world, (int) Math.floor(box.getDouble("min.x")), (int) Math.floor(box.getDouble("min.y")),
                (int) Math.floor(box.getDouble("min.z")), (int) Math.floor(box.getDouble("max.x")),
                (int) Math.floor(box.getDouble("max.y")), (int) Math.floor(box.getDouble("max.z"))), null);
    }

    /** Whether this is the box (true) or the radius around the spawn (false). */
    public boolean isBox() {
        return world != null;
    }

    /** The box's world, or null for the fallback. */
    public String world() {
        return world;
    }

    /**
     * Whether a position is inside. {@code spawnX} and {@code spawnZ} are the spawn of the position's world; only
     * the fallback reads them.
     */
    public boolean contains(String inWorld, double x, double y, double z, double spawnX, double spawnZ) {
        if (world != null) {
            if (!world.equals(inWorld)) {
                return false;
            }
            int bx = (int) Math.floor(x);
            int by = (int) Math.floor(y);
            int bz = (int) Math.floor(z);
            return bx >= minX && bx <= maxX && by >= minY && by <= maxY && bz >= minZ && bz <= maxZ;
        }
        double dx = x - spawnX;
        double dz = z - spawnZ;
        return dx * dx + dz * dz <= (double) FALLBACK_RADIUS * FALLBACK_RADIUS;
    }
}
