package be.dbsdw.minigames.pulse;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What the live map (staff.dbsdw.com/map) is told, collected between two pushes: where the online players stand and
 * which columns changed. Pure data, no Bukkit: {@link LiveFeed} fills it from events and sends {@link #drain}.
 *
 * <p>A column that changes many times between two pushes is sent once with its latest state (a felled tree or an
 * explosion would otherwise flood the connection), and at most {@code maxBlocks} columns go in one push; the rest of
 * that batch is dropped and counted, because the map only needs to be live, not complete.
 */
final class LiveBatch {
    /** A player's last known place. */
    record Pos(String name, String world, double x, double y, double z, float yaw, double health, String mode) {
        boolean sameSpot(Pos o) {
            double dx = x - o.x;
            double dy = y - o.y;
            double dz = z - o.z;
            return dx * dx + dy * dy + dz * dz < 0.04 && Math.abs(yaw - o.yaw) < 4 && world.equals(o.world)
                    && Math.abs(health - o.health) < 0.5;
        }
    }

    private record Column(String world, int x, int z) { }

    /** How long the full player list may go unsent when nothing moves: the hub treats a silent feed as offline. */
    static final long HEARTBEAT_MS = 10_000;

    private final int maxBlocks;
    private final Map<UUID, Pos> players = new ConcurrentHashMap<>();
    private final Map<Column, JsonObject> blocks = new LinkedHashMap<>();
    private volatile boolean playersChanged;
    private long lastSend;
    private int dropped;

    LiveBatch(int maxBlocks) {
        this.maxBlocks = maxBlocks;
    }

    /** Returns false when the player did not really move (nothing to tell). */
    boolean position(UUID id, Pos pos) {
        Pos old = players.put(id, pos);
        if (old == null || !old.sameSpot(pos)) {
            playersChanged = true;
            return true;
        }
        return false;
    }

    Pos position(UUID id) {
        return players.get(id);
    }

    void remove(UUID id) {
        if (players.remove(id) != null) {
            playersChanged = true;
        }
    }

    int online() {
        return players.size();
    }

    /** {@code py}/{@code pb}: the block that was changed; {@code y}/{@code top}: the highest block of that column now. */
    void block(String world, int x, int z, int y, String top, int py, String changed, String action, String who) {
        JsonObject e = new JsonObject();
        e.addProperty("w", world);
        e.addProperty("x", x);
        e.addProperty("z", z);
        e.addProperty("y", y);
        e.addProperty("b", top);
        e.addProperty("py", py);
        e.addProperty("pb", changed);
        e.addProperty("a", action);
        if (who != null && !who.isEmpty()) {
            e.addProperty("p", who);
        }
        synchronized (blocks) {
            Column key = new Column(world, x, z);
            if (!blocks.containsKey(key) && blocks.size() >= maxBlocks) {
                dropped++;
                return;
            }
            blocks.put(key, e);
        }
    }

    /**
     * The next push body, or null when there is nothing to say. The player list goes out as soon as someone moved,
     * and as a heartbeat on a quiet server so the hub does not take the feed for gone.
     */
    JsonObject drain(String server, long now) {
        List<JsonObject> changed;
        synchronized (blocks) {
            changed = new ArrayList<>(blocks.values());
            blocks.clear();
        }
        boolean withPlayers = playersChanged || now - lastSend >= HEARTBEAT_MS;
        if (changed.isEmpty() && !withPlayers) {
            return null;
        }
        JsonObject body = new JsonObject();
        body.addProperty("server", server);
        if (withPlayers) {
            playersChanged = false;
            JsonArray list = new JsonArray();
            for (Map.Entry<UUID, Pos> en : players.entrySet()) {
                Pos p = en.getValue();
                JsonObject o = new JsonObject();
                o.addProperty("u", en.getKey().toString());
                o.addProperty("n", p.name());
                o.addProperty("w", p.world());
                o.addProperty("x", Math.round(p.x() * 10) / 10.0);
                o.addProperty("y", Math.round(p.y() * 10) / 10.0);
                o.addProperty("z", Math.round(p.z() * 10) / 10.0);
                o.addProperty("r", Math.round(p.yaw()));
                o.addProperty("h", Math.round(p.health() * 10) / 10.0);
                o.addProperty("m", p.mode());
                list.add(o);
            }
            body.add("players", list);
        }
        if (!changed.isEmpty()) {
            JsonArray list = new JsonArray();
            changed.forEach(list::add);
            body.add("blocks", list);
        }
        lastSend = now;
        return body;
    }

    /** Columns dropped since the last call (a batch over the cap). */
    int takeDropped() {
        synchronized (blocks) {
            int d = dropped;
            dropped = 0;
            return d;
        }
    }
}
