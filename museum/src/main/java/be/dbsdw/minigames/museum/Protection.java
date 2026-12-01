package be.dbsdw.minigames.museum;

import io.papermc.paper.event.entity.EntityInsideBlockEvent;
import io.papermc.paper.event.entity.EntityPortalReadyEvent;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;

/**
 * Nothing in the museum dimension can be changed by hand: no building or breaking, no damage, no frames or stands
 * touched, no mobs. The exit portal and falling off the island take the player out or back.
 *
 * <p>The exit portal is made of real nether portal blocks, but vanilla portal travel never starts in the museum:
 * being inside a portal block is cancelled ({@link EntityInsideBlockEvent}), so nobody ends up in the Nether.
 * Teleports never run inside a movement event: Folia would finish handling that movement packet in the old world
 * ("World mismatch"), so they go to the player's scheduler for the next tick.
 */
final class Protection implements Listener {
    private final Plugin plugin;
    private final Rooms rooms;
    private final Travel travel;

    Protection(Plugin plugin, Rooms rooms, Travel travel) {
        this.plugin = plugin;
        this.rooms = rooms;
        this.travel = travel;
    }

    /** Leaves the museum on the player's next tick, never in the middle of an event. */
    private void leaveLater(Player player) {
        player.getScheduler().run(plugin, task -> travel.leave(player), null);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInsidePortal(EntityInsideBlockEvent event) {
        if (event.getBlock().getType() == Material.NETHER_PORTAL && in(event.getBlock().getLocation())) {
            event.setCancelled(true);
            if (event.getEntity() instanceof Player player) {
                leaveLater(player);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPortalReady(EntityPortalReadyEvent event) {
        deny(event, event.getEntity().getLocation());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onEntityPortal(EntityPortalEvent event) {
        deny(event, event.getFrom());
    }

    private boolean in(Location loc) {
        return loc != null && rooms.isMuseum(loc.getWorld());
    }

    private void deny(Cancellable event, Location loc) {
        if (in(loc)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBreak(BlockBreakEvent event) {
        deny(event, event.getBlock().getLocation());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlace(BlockPlaceEvent event) {
        deny(event, event.getBlock().getLocation());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onEmpty(PlayerBucketEmptyEvent event) {
        deny(event, event.getBlock().getLocation());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onFill(PlayerBucketFillEvent event) {
        deny(event, event.getBlock().getLocation());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onHangingBreak(HangingBreakEvent event) {
        deny(event, event.getEntity().getLocation());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamage(EntityDamageEvent event) {
        Entity entity = event.getEntity();
        if (in(entity.getLocation()) && (entity instanceof Player || entity instanceof ItemFrame || entity instanceof ArmorStand)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onManipulate(PlayerArmorStandManipulateEvent event) {
        deny(event, event.getRightClicked().getLocation());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(PlayerDropItemEvent event) {
        deny(event, event.getPlayer().getLocation());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickup(EntityPickupItemEvent event) {
        deny(event, event.getEntity().getLocation());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onProjectile(ProjectileLaunchEvent event) {
        deny(event, event.getEntity().getLocation());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onSpawn(CreatureSpawnEvent event) {
        if (event.getSpawnReason() != CreatureSpawnEvent.SpawnReason.CUSTOM) {
            deny(event, event.getLocation());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChange(EntityChangeBlockEvent event) {
        deny(event, event.getBlock().getLocation());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onExplode(EntityExplodeEvent event) {
        deny(event, event.getLocation());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBlockExplode(BlockExplodeEvent event) {
        deny(event, event.getBlock().getLocation());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTeleport(PlayerTeleportEvent event) {
        PlayerTeleportEvent.TeleportCause cause = event.getCause();
        if ((cause == PlayerTeleportEvent.TeleportCause.ENDER_PEARL || cause == PlayerTeleportEvent.TeleportCause.CONSUMABLE_EFFECT)
                && in(event.getFrom())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPortal(PlayerPortalEvent event) {
        if (in(event.getFrom())) {
            event.setCancelled(true);
            leaveLater(event.getPlayer());
        }
    }

    /** Stepping into the exit portal leaves at once; falling off the island goes back to the arrival point. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        if (!in(to) || (event.getFrom().getBlockX() == to.getBlockX() && event.getFrom().getBlockY() == to.getBlockY()
                && event.getFrom().getBlockZ() == to.getBlockZ())) {
            return;
        }
        Player player = event.getPlayer();
        if (to.getBlock().getType() == Material.NETHER_PORTAL) {
            leaveLater(player);
        } else if (to.getY() < rooms.originY() - 8) {
            int room = rooms.roomAt(to);
            if (room >= 0) {
                player.getScheduler().run(plugin, task -> player.teleportAsync(rooms.spawn(room)), null);
            } else {
                leaveLater(player);
            }
        }
    }
}
