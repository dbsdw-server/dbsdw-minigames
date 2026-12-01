package be.dbsdw.minigames.museum;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.plugin.Plugin;

/** The museum gate at the spawn: walking into its box takes the player to their own museum. */
final class Gate implements Listener {
    private final Plugin plugin;
    private final Travel travel;
    private final NamespacedKey world;
    private final int[] box;
    private final Map<UUID, Long> last = new ConcurrentHashMap<>();

    private Gate(Plugin plugin, Travel travel, NamespacedKey world, int[] box) {
        this.plugin = plugin;
        this.travel = travel;
        this.world = world;
        this.box = box;
    }

    /** From config {@code gate: {world: ..., box: [x1, y1, z1, x2, y2, z2]}}; null when there is no gate. */
    static Gate load(Plugin plugin, ConfigurationSection config, Travel travel) {
        if (config == null || !config.getBoolean("enabled", true)) {
            return null;
        }
        NamespacedKey key = NamespacedKey.fromString(config.getString("world", "minecraft:overworld"));
        List<Integer> b = config.getIntegerList("box");
        if (key == null || b.size() != 6) {
            return null;
        }
        return new Gate(plugin, travel, key, new int[] {Math.min(b.get(0), b.get(3)), Math.min(b.get(1), b.get(4)), Math.min(b.get(2), b.get(5)),
                Math.max(b.get(0), b.get(3)), Math.max(b.get(1), b.get(4)), Math.max(b.get(2), b.get(5))});
    }

    boolean inside(Location loc) {
        int x = loc.getBlockX();
        int y = loc.getBlockY();
        int z = loc.getBlockZ();
        return loc.getWorld().getKey().equals(world) && x >= box[0] && x <= box[3] && y >= box[1] && y <= box[4]
                && z >= box[2] && z <= box[5];
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        Location from = event.getFrom();
        if (to.getBlockX() == from.getBlockX() && to.getBlockY() == from.getBlockY() && to.getBlockZ() == from.getBlockZ()) {
            return;
        }
        if (!inside(to) || inside(from)) {
            return;
        }
        Player player = event.getPlayer();
        long now = System.currentTimeMillis();
        Long previous = last.put(player.getUniqueId(), now);
        if (previous != null && now - previous < 5000) {
            return;
        }
        // the return point is where the player stood before stepping in; teleport on the next tick, not in the event
        Location before = from.clone();
        player.getScheduler().run(plugin, task -> travel.visit(player, player.getUniqueId(), false, before), null);
    }
}
