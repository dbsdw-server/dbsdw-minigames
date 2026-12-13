package be.dbsdw.minigames.watch;

import com.google.gson.JsonArray;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;

/**
 * Motion recording for every online player, sampled every tick on the player's own scheduler, so every case
 * has a video: a case can escalate from the very first checkpoint, before any level change. A recording is
 * kept after a quit while the player is still watched, so a case that escalates after the quit has its video.
 */
public final class Recorders {
    private final Plugin plugin;
    private final int capacity;
    private final Map<UUID, MotionRecorder> recorders = new HashMap<>();
    private final Map<UUID, ScheduledTask> tasks = new HashMap<>();

    public Recorders(Plugin plugin, int seconds) {
        this.plugin = plugin;
        this.capacity = Math.max(20, seconds * 20);
    }

    /** Follows a level change: a dropped watch forgets the recording of a player who is no longer online. */
    public synchronized void level(UUID id, WatchLevel after) {
        if (after != null) {
            start(id);
        } else if (!tasks.containsKey(id)) {
            recorders.remove(id);
        }
    }

    /** The player left: stop sampling; keep the recording only while {@code watched} (a case may follow). */
    public synchronized void quit(UUID id, boolean watched) {
        ScheduledTask task = tasks.remove(id);
        if (task != null) {
            task.cancel();
        }
        if (!watched) {
            recorders.remove(id);
        }
    }

    /** Starts recording if the player is online and not recorded yet. */
    public synchronized void start(UUID id) {
        if (tasks.containsKey(id)) {
            return;
        }
        Player player = Bukkit.getPlayer(id);
        if (player == null) {
            return;
        }
        MotionRecorder recorder = recorders.computeIfAbsent(id, k -> new MotionRecorder(capacity));
        ScheduledTask task = player.getScheduler().runAtFixedRate(plugin, t -> sample(player, recorder),
                () -> retired(id), 1, 1);
        if (task != null) {
            tasks.put(id, task);
        }
    }

    private synchronized void retired(UUID id) {
        tasks.remove(id);
    }

    private static void sample(Player player, MotionRecorder recorder) {
        Location l = player.getLocation();
        Vector v = player.getVelocity();
        recorder.sample(System.currentTimeMillis(), l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch(),
                v.getX(), v.getY(), v.getZ(), ((Entity) player).isOnGround());
    }

    public synchronized void swing(UUID id) {
        MotionRecorder r = recorders.get(id);
        if (r != null) {
            r.swing();
        }
    }

    public synchronized void setback(UUID id) {
        MotionRecorder r = recorders.get(id);
        if (r != null) {
            r.setback();
        }
    }

    public synchronized void attack(UUID id, double dx, double dy, double dz) {
        MotionRecorder r = recorders.get(id);
        if (r != null) {
            r.attack(dx, dy, dz);
        }
    }

    public synchronized JsonArray recording(UUID id) {
        MotionRecorder r = recorders.get(id);
        return r == null ? new JsonArray() : r.toJson();
    }

    public synchronized void stopAll() {
        tasks.values().forEach(ScheduledTask::cancel);
        tasks.clear();
    }
}
