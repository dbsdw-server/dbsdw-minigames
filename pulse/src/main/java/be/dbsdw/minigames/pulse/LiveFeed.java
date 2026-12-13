package be.dbsdw.minigames.pulse;

import com.google.gson.JsonObject;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Feeds the live map on staff.dbsdw.com: where the online players are and which blocks were placed, broken,
 * burnt or blown up, pushed to the decider (POST live/push) twice a second while something happens.
 *
 * <p>Folia-safe: events only read, everything that touches the world (the highest block of a changed column) runs
 * on the region that owns it, and the HTTP push happens on the async scheduler. It never changes the game and never
 * waits for the decider; a push that fails is dropped (the map only needs to be live). Players who opted out of
 * Pulse, the ignored bots and vanished staff are not shown.
 */
final class LiveFeed implements Listener {
    private static final int EXPLOSION_COLUMNS = 160;

    private final JavaPlugin plugin;
    private final PulseClient client;
    private final Sessions sessions;
    private final String server;
    private final LiveBatch batch;
    private final Logger log;
    private final AtomicBoolean inFlight = new AtomicBoolean();
    private long lastWarn;

    LiveFeed(JavaPlugin plugin, PulseClient client, Sessions sessions, String server, int maxBlocks) {
        this.plugin = plugin;
        this.client = client;
        this.sessions = sessions;
        this.server = server;
        this.batch = new LiveBatch(maxBlocks);
        this.log = plugin.getLogger();
    }

    void start(long flushMs) {
        plugin.getServer().getAsyncScheduler().runAtFixedRate(plugin, t -> flush(), 2000, Math.max(100, flushMs),
                TimeUnit.MILLISECONDS);
        for (Player p : plugin.getServer().getOnlinePlayers()) { // a reload with players online
            p.getScheduler().run(plugin, t -> see(p), null);
        }
    }

    LiveBatch batch() {
        return batch;
    }

    // ---------------------------------------------------------------- players
    private boolean shown(Player p) {
        return !sessions.ignored(p.getName()) && !sessions.optedOut(p.getUniqueId()) && !p.hasMetadata("vanished");
    }

    private void see(Player p) {
        see(p, p.getLocation());
    }

    private void see(Player p, Location at) {
        if (at.getWorld() == null) {
            return;
        }
        if (!shown(p)) {
            batch.remove(p.getUniqueId());
            return;
        }
        GameMode mode = p.getGameMode();
        batch.position(p.getUniqueId(), new LiveBatch.Pos(p.getName(), at.getWorld().getName(), at.getX(), at.getY(),
                at.getZ(), at.getYaw(), p.getHealth(), mode.name().toLowerCase(java.util.Locale.ROOT)));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        see(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        batch.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        see(event.getPlayer(), to);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        see(event.getPlayer(), event.getTo());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorld(PlayerChangedWorldEvent event) {
        see(event.getPlayer());
    }

    // ---------------------------------------------------------------- blocks
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        changed(event.getBlock(), "place", event.getPlayer().getName());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        changed(event.getBlock(), "break", event.getPlayer().getName());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        changed(event.getBlock(), "place", event.getPlayer().getName());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        changed(event.getBlock(), "break", event.getPlayer().getName());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent event) {
        changed(event.getBlock(), "burn", null);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDecay(LeavesDecayEvent event) {
        changed(event.getBlock(), "fade", null);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent event) {
        explosion(event.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        explosion(event.blockList());
    }

    private void explosion(List<Block> blocks) {
        int n = 0;
        for (Block b : blocks) {
            if (n++ >= EXPLOSION_COLUMNS) {
                break;
            }
            changed(b, "explode", null);
        }
    }

    /**
     * A column changed: next tick, on the region that owns it (the event may come before the change is applied),
     * read the highest block of the column and what the changed block is now.
     */
    private void changed(Block block, String action, String who) {
        World world = block.getWorld();
        int x = block.getX();
        int y = block.getY();
        int z = block.getZ();
        String before = key(block);
        plugin.getServer().getRegionScheduler().run(plugin, world, x >> 4, z >> 4, t -> {
            int top = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING);
            String topName = key(world.getBlockAt(x, top, z));
            String now = key(world.getBlockAt(x, y, z));
            // a break shows the block that was removed, a place the block that stands there now
            String shown = "place".equals(action) ? now : before;
            batch.block(world.getName(), x, z, top, topName, y, shown, action, who);
        });
    }

    private static String key(Block b) {
        return b.getType().getKey().getKey();
    }

    // ---------------------------------------------------------------- push
    void flush() {
        if (client == null || inFlight.get()) {
            return;
        }
        JsonObject body = batch.drain(server, System.currentTimeMillis());
        if (body == null) {
            return;
        }
        if (!inFlight.compareAndSet(false, true)) {
            return;
        }
        client.post("live/push", body).whenComplete((r, e) -> {
            inFlight.set(false);
            if (e != null) {
                long now = System.currentTimeMillis();
                if (now - lastWarn > 60_000) {
                    lastWarn = now;
                    log.warning("Live map push failed (the map shows the last state): " + e.getMessage());
                }
            }
        });
        int dropped = batch.takeDropped();
        if (dropped > 0) {
            log.fine("Live map: " + dropped + " changed columns were left out of a push (too many at once)");
        }
    }
}
