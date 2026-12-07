package be.dbsdw.minigames.pulse;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Every 10 seconds, on each player's own thread (Folia-safe): ping, how smoothly the player's region ticks, AFK or
 * active, alone or not, and the position. A separate async pass pairs players who are near each other.
 *
 * <p>The region's TPS is measured, not asked: the task is due every 200 ticks, so if it comes 20 s apart instead of
 * 10 s, that region ran at about 10 TPS. This works on Paper and Folia alike.
 */
final class Sampler implements ActivityListener.Activity {
    static final long PERIOD_TICKS = 200;
    static final long PERIOD_MS = PERIOD_TICKS * 50;

    private record Pos(String world, double x, double z, String name) {}

    private static final class State {
        Location last;
        float yaw;
        float pitch;
        long lastRun;
        volatile long lastTouch;
        ScheduledTask task;
    }

    private final Plugin plugin;
    private final Sessions sessions;
    private final long afkMillis;
    private final double nearSq;
    private final Map<UUID, State> states = new ConcurrentHashMap<>();
    private final Map<UUID, Pos> positions = new ConcurrentHashMap<>();

    Sampler(Plugin plugin, Sessions sessions, long afkMillis, double nearBlocks) {
        this.plugin = plugin;
        this.sessions = sessions;
        this.afkMillis = afkMillis;
        this.nearSq = nearBlocks * nearBlocks;
    }

    @Override
    public void touched(UUID id) {
        State st = states.get(id);
        if (st != null) {
            st.lastTouch = System.currentTimeMillis();
        }
    }

    void start(Player player) {
        stop(player.getUniqueId());
        State st = new State();
        st.lastRun = System.currentTimeMillis();
        st.lastTouch = st.lastRun;
        states.put(player.getUniqueId(), st);
        st.task = player.getScheduler().runAtFixedRate(plugin, t -> sample(player, st), () -> stop(player.getUniqueId()),
                PERIOD_TICKS, PERIOD_TICKS);
    }

    void stop(UUID id) {
        State st = states.remove(id);
        positions.remove(id);
        if (st != null && st.task != null) {
            st.task.cancel();
        }
    }

    void stopAll() {
        for (UUID id : new ArrayList<>(states.keySet())) {
            stop(id);
        }
    }

    private void sample(Player player, State st) {
        Session s = sessions.get(player.getUniqueId());
        long now = System.currentTimeMillis();
        long elapsed = Math.max(1, now - st.lastRun);
        st.lastRun = now;
        if (s == null) {
            return;
        }
        double tps = Math.min(20.0, 20.0 * PERIOD_MS / elapsed);
        Location loc = player.getLocation();
        boolean moved = st.last == null || !loc.getWorld().equals(st.last.getWorld())
                || loc.distanceSquared(st.last) > 0.25 || Math.abs(loc.getYaw() - st.yaw) > 2
                || Math.abs(loc.getPitch() - st.pitch) > 2;
        if (moved) {
            st.lastTouch = now;
        }
        st.last = loc;
        st.yaw = loc.getYaw();
        st.pitch = loc.getPitch();
        boolean afk = now - st.lastTouch >= afkMillis;
        boolean alone = Bukkit.getOnlinePlayers().size() <= 1;
        s.brandIfMissing(player.getClientBrandName());
        s.sample(now, player.getPing(), tps, afk, alone);
        positions.put(player.getUniqueId(), new Pos(loc.getWorld().getName(), loc.getX(), loc.getZ(), player.getName()));
    }

    /** Async, every 10 s: everyone within the near distance of someone else gets 10 s together with them. */
    void pairUp() {
        List<Map.Entry<UUID, Pos>> list = new ArrayList<>(positions.entrySet());
        for (int i = 0; i < list.size(); i++) {
            Pos a = list.get(i).getValue();
            for (int j = i + 1; j < list.size(); j++) {
                Pos b = list.get(j).getValue();
                double dx = a.x() - b.x(), dz = a.z() - b.z();
                if (a.world().equals(b.world()) && dx * dx + dz * dz <= nearSq) {
                    UUID ia = list.get(i).getKey(), ib = list.get(j).getKey();
                    Session sa = sessions.get(ia), sb = sessions.get(ib);
                    if (sa != null) {
                        sa.near(ib, b.name(), PERIOD_MS / 1000);
                    }
                    if (sb != null) {
                        sb.near(ia, a.name(), PERIOD_MS / 1000);
                    }
                }
            }
        }
    }
}
