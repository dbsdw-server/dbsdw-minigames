package be.dbsdw.minigames.watch;

import io.papermc.paper.event.player.PlayerArmSwingEvent;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.util.RayTraceResult;

/**
 * Remembers, per online player, the recent things that excuse odd movement or combat: knockback, damage,
 * teleports, riptide, the last moves and the last hit. Events arrive on the player's region thread; the
 * fields are read there too when a flag comes in, so plain volatile fields are enough.
 */
public final class ContextTracker implements Listener {
    /** Moves kept for the yaw-snap measure: about one second. */
    static final int MOVES = 20;
    /** A teleport this soon after a Vulcan setback is that setback. */
    static final long SETBACK_TELEPORT_MS = 1000;

    /** One player's recent history. */
    public static final class Track {
        volatile long knockbackAt = Long.MIN_VALUE / 2;
        volatile long damageAt = Long.MIN_VALUE / 2;
        volatile long teleportAt = Long.MIN_VALUE / 2;
        volatile long setbackAt = Long.MIN_VALUE / 2;
        volatile long riptideAt = Long.MIN_VALUE / 2;
        volatile long hitAt = Long.MIN_VALUE / 2;
        volatile double hitDistance = Double.NaN;
        volatile double horizontalSpeed = Double.NaN;
        volatile double deltaY = Double.NaN;
        private final long[] moveTimes = new long[MOVES];
        private final float[] yawDeltas = new float[MOVES];
        private int moveIndex;

        synchronized void move(long now, float yawDelta) {
            moveTimes[moveIndex] = now;
            yawDeltas[moveIndex] = Math.abs(yawDelta);
            moveIndex = (moveIndex + 1) % MOVES;
        }

        /** Biggest yaw change between two moves in the last second. */
        synchronized double yawSnap(long now) {
            double max = 0;
            for (int i = 0; i < MOVES; i++) {
                if (now - moveTimes[i] <= 1000) {
                    max = Math.max(max, yawDeltas[i]);
                }
            }
            return max;
        }
    }

    private final Map<UUID, Track> tracks = new ConcurrentHashMap<>();
    private final Recorders recorders;

    public ContextTracker(Recorders recorders) {
        this.recorders = recorders;
    }

    public Track track(UUID id) {
        return tracks.computeIfAbsent(id, k -> new Track());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        Track t = track(event.getPlayer().getUniqueId());
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        if (dx != 0 || dz != 0 || to.getY() != from.getY()) {
            t.horizontalSpeed = Math.sqrt(dx * dx + dz * dz);
            t.deltaY = to.getY() - from.getY();
        }
        t.move(System.currentTimeMillis(), wrap(to.getYaw() - from.getYaw()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVelocity(PlayerVelocityEvent event) {
        track(event.getPlayer().getUniqueId()).knockbackAt = System.currentTimeMillis();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player) {
            track(player.getUniqueId()).damageAt = System.currentTimeMillis();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player attacker) {
            Entity target = event.getEntity();
            Location eye = attacker.getEyeLocation();
            Location aim = target instanceof LivingEntity living ? living.getEyeLocation() : target.getLocation();
            // Reach = eye to the nearest point of the target's box along the look direction, else to its eyes.
            RayTraceResult ray = target.getBoundingBox().rayTrace(eye.toVector(), eye.getDirection(), 8);
            double distance = ray != null ? ray.getHitPosition().distance(eye.toVector()) : eye.distance(aim);
            Track t = track(attacker.getUniqueId());
            t.hitAt = System.currentTimeMillis();
            t.hitDistance = distance;
            recorders.attack(attacker.getUniqueId(), aim.getX() - eye.getX(), aim.getY() - eye.getY(),
                    aim.getZ() - eye.getZ());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwing(PlayerArmSwingEvent event) {
        recorders.swing(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        Track t = track(event.getPlayer().getUniqueId());
        long now = System.currentTimeMillis();
        // Vulcan pulls cheaters back with a teleport; that is no excuse for their next flags.
        if (now - t.setbackAt > SETBACK_TELEPORT_MS) {
            t.teleportAt = now;
        }
    }

    /** A Vulcan setback: remember it so the teleport that follows is not taken for an excuse. */
    public void setback(UUID id, long when) {
        track(id).setbackAt = when;
        recorders.setback(id);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        track(event.getPlayer().getUniqueId()).teleportAt = System.currentTimeMillis();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorld(PlayerChangedWorldEvent event) {
        track(event.getPlayer().getUniqueId()).teleportAt = System.currentTimeMillis();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRiptide(PlayerRiptideEvent event) {
        track(event.getPlayer().getUniqueId()).riptideAt = System.currentTimeMillis();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        tracks.remove(event.getPlayer().getUniqueId());
    }

    static float wrap(float degrees) {
        float d = degrees % 360;
        if (d > 180) {
            d -= 360;
        } else if (d < -180) {
            d += 360;
        }
        return d;
    }
}
