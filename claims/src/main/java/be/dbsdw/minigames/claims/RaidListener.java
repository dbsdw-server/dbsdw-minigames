package be.dbsdw.minigames.claims;

import be.dbsdw.minigames.claims.ForeignBlocks.Lookup;
import be.dbsdw.minigames.claims.RaidRules.Placed;
import be.dbsdw.minigames.claims.RaidRules.Verdict;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.TileState;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;

/**
 * Claimed players outside their own claim, against other players' things in the wilderness (claims themselves are
 * {@link ProtectionListener}'s): no raiding, no looting, no explosives or lava at other bases, no hoppers under other
 * people's chests, no pistons into other bases. Trap walls and loose blocks stay breakable. Unclaimed players who raid
 * get a raid mark (no claim for 24 h).
 */
final class RaidListener implements Listener {
    private static final Set<String> DANGEROUS_DISPENSE = Set.of("LAVA_BUCKET", "TNT", "FIRE_CHARGE",
            "FLINT_AND_STEEL", "END_CRYSTAL", "TNT_MINECART", "WITHER_SKELETON_SKULL", "POWDER_SNOW_BUCKET");

    private final Claims c;

    RaidListener(Claims claims) {
        this.c = claims;
    }

    // ------------------------------------------------------------------ pure helpers

    /** Is breaking/opening this block a raid by {@code actor}? Containers and markers count anywhere; plain blocks only
     * when part of a base. Unknown is never a raid. */
    static boolean isRaid(Lookup l, boolean lootable, OwnerId actor, Function<UUID, OwnerId> owners) {
        return l.known() && l.placed() != null && !actor.equals(owners.apply(l.placed().placer()))
                && (lootable || l.baseBlock());
    }

    static boolean dangerousDispense(String material) {
        return DANGEROUS_DISPENSE.contains(material);
    }

    // ------------------------------------------------------------------ helpers

    /** A claimed player outside any claim, in a world with claims, not in staff bypass. */
    private boolean bound(Player p, Block where) {
        return c.claimWorld(where.getWorld().getName()) && c.ownerAt(where) == null && c.status(p).bound() && !c.bypassing(p);
    }

    private Lookup lookup(Block b, long now) {
        return c.foreign.lookup(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), c.tracker.tilePlacer(b),
                c.tracker.fresh(b, now), now);
    }

    private Verdict verdict(Player p, Block b, long now) {
        Lookup l = lookup(b, now);
        String type = b.getType().name();
        OwnerId actor = c.ownerOf(p);
        if (RaidRules.isContainer(type) || b.getState(false) instanceof TileState && b.getState(false) instanceof org.bukkit.inventory.InventoryHolder) {
            return c.raid.containerOutside(actor, c.teams::ownerOf, l.placed(), l.known());
        }
        if (RaidRules.isMarker(type)) {
            return c.raid.markerOutside(actor, c.teams::ownerOf, l.placed(), l.known());
        }
        Verdict v = c.raid.breakOutside(actor, c.teams::ownerOf, l.placed(), l.known(), l.baseBlock(), now);
        if (v == Verdict.CHECKING && RaidRules.isTerrain(type) && c.foreign.failing(b.getWorld().getName(), b.getX() >> 4, b.getZ() >> 4)) {
            return Verdict.ALLOW; // the decider is down: mining natural ground must keep working
        }
        return v;
    }

    /** Ask the decider about the chunks around a claimed player before they start digging there. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(org.bukkit.event.player.PlayerMoveEvent e) {
        Location from = e.getFrom();
        Location to = e.getTo();
        if (from.getBlockX() >> 4 == to.getBlockX() >> 4 && from.getBlockZ() >> 4 == to.getBlockZ() >> 4
                && from.getWorld() == to.getWorld()) {
            return;
        }
        Player p = e.getPlayer();
        if (!c.claimWorld(to.getWorld().getName()) || !c.status(p).bound()) {
            return;
        }
        long now = System.currentTimeMillis();
        int cx = to.getBlockX() >> 4;
        int cz = to.getBlockZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                c.foreign.prefetch(to.getWorld().getName(), cx + dx, cz + dz, now);
            }
        }
    }

    /** Tells the player why; true when the action must be cancelled. */
    private boolean refuse(Player p, Verdict v) {
        if (v == Verdict.ALLOW) {
            return false;
        }
        c.notice(p, v == Verdict.CHECKING ? "raid.checking" : "raid.denied");
        return true;
    }

    // ------------------------------------------------------------------ blocks

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        Block b = e.getBlock();
        if (bound(p, b) && refuse(p, verdict(p, b, System.currentTimeMillis()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreakDone(BlockBreakEvent e) {
        Player p = e.getPlayer();
        Block b = e.getBlock();
        if (!c.claimWorld(b.getWorld().getName()) || c.ownerAt(b) != null || c.status(p).bound()) {
            return;
        }
        long now = System.currentTimeMillis();
        boolean lootable = RaidRules.isContainer(b.getType().name()) || RaidRules.isMarker(b.getType().name());
        Lookup l = lookup(b, now);
        OwnerId actor = c.ownerOf(p);
        if (l.known()) {
            if (isRaid(l, lootable, actor, c.teams::ownerOf)) {
                c.book.markRaid(actor, p.getUniqueId(), now);
            }
            return;
        }
        // the decider's answer comes later; the block is gone but its record there is not
        String world = b.getWorld().getName();
        int x = b.getX();
        int y = b.getY();
        int z = b.getZ();
        UUID who = p.getUniqueId();
        c.foreign.load(world, x >> 4, z >> 4, now).thenAccept(data -> {
            Placed placed = data.blocks().get(PlacementTracker.pack(x, y, z));
            Lookup later = c.foreign.lookup(world, x, y, z, placed, null, now);
            Lookup asOld = placed == null ? later : new Lookup(true, placed, later.baseBlock() || data.base());
            if (isRaid(asOld, lootable, actor, c.teams::ownerOf)) {
                c.book.markRaid(actor, who, now);
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent e) {
        if (!(e.getPlayer() instanceof Player p)) {
            return;
        }
        long now = System.currentTimeMillis();
        for (Block b : ProtectionListener.blocksOf(e.getInventory().getHolder(false))) {
            if (!c.claimWorld(b.getWorld().getName()) || c.ownerAt(b) != null) {
                continue;
            }
            OwnerId actor = c.ownerOf(p);
            if (c.status(p).bound() && !c.bypassing(p)) {
                Lookup l = lookup(b, now);
                if (refuse(p, c.raid.containerOutside(actor, c.teams::ownerOf, l.placed(), l.known()))) {
                    e.setCancelled(true);
                    return;
                }
            } else if (isRaid(lookup(b, now), true, actor, c.teams::ownerOf)) {
                c.book.markRaid(actor, p.getUniqueId(), now);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        Block b = e.getBlockPlaced();
        if (!bound(p, b)) {
            return;
        }
        Material m = b.getType();
        if (m == Material.TNT || m == Material.WITHER_SKELETON_SKULL || m == Material.WITHER_SKELETON_WALL_SKULL
                || m == Material.RESPAWN_ANCHOR && b.getWorld().getEnvironment() != World.Environment.NETHER) {
            e.setCancelled(true);
            c.notice(p, "raid.no-explosives");
            return;
        }
        long now = System.currentTimeMillis();
        if (m == Material.HOPPER) {
            Block above = b.getRelative(BlockFace.UP);
            if (above.getState(false) instanceof org.bukkit.inventory.InventoryHolder && refuse(p, verdict(p, above, now))) {
                e.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent e) {
        Player p = e.getPlayer();
        if (p == null || !bound(p, e.getBlock())) {
            return;
        }
        String type = e.getEntityType().name();
        if (type.equals("END_CRYSTAL") || type.equals("TNT_MINECART")) {
            e.setCancelled(true);
            c.notice(p, "raid.no-explosives");
            return;
        }
        if (type.equals("HOPPER_MINECART")) {
            Block above = e.getBlock().getRelative(BlockFace.UP, 2);
            Block near = e.getBlock().getRelative(BlockFace.UP);
            long now = System.currentTimeMillis();
            for (Block b : new Block[] {near, above}) {
                if (b.getState(false) instanceof org.bukkit.inventory.InventoryHolder && refuse(p, verdict(p, b, now))) {
                    e.setCancelled(true);
                    return;
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExplosiveUse(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || b == null || !bound(e.getPlayer(), b)) {
            return;
        }
        boolean anchor = b.getType() == Material.RESPAWN_ANCHOR && b.getWorld().getEnvironment() != World.Environment.NETHER;
        boolean bed = b.getType().name().endsWith("_BED") && b.getWorld().getEnvironment() != World.Environment.NORMAL;
        if (anchor || bed) {
            e.setCancelled(true);
            c.notice(e.getPlayer(), "raid.no-explosives");
        }
    }

    private boolean nearOtherBase(Player p, Location at) {
        Verdict v = c.foreign.nearForeignBase(at.getWorld().getName(), at.getBlockX(), at.getBlockY(), at.getBlockZ(),
                c.ownerOf(p), System.currentTimeMillis());
        return refuse(p, v);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLava(PlayerBucketEmptyEvent e) {
        Block target = e.getBlockClicked().getRelative(e.getBlockFace());
        if (e.getBucket() == Material.LAVA_BUCKET && bound(e.getPlayer(), target) && nearOtherBase(e.getPlayer(), target.getLocation())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        Player p = e.getPlayer();
        if (p != null && bound(p, e.getBlock()) && nearOtherBase(p, e.getBlock().getLocation())) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ machines

    private OwnerId boundPlacer(Placed placed, Block at) {
        if (placed == null) {
            return null;
        }
        OwnerId o = c.teams.ownerOf(placed.placer());
        return c.book.status(o).bound() && !o.equals(c.ownerAt(at)) ? o : null;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDispense(BlockDispenseEvent e) {
        Block d = e.getBlock();
        if (!c.claimWorld(d.getWorld().getName()) || !dangerousDispense(e.getItem().getType().name())) {
            return;
        }
        if (boundPlacer(c.tracker.tilePlacer(d), d) != null) {
            e.setCancelled(true); // a claimed team's dispenser outside its claim: no lava, fire or TNT
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        if (!pistonOk(e.getBlock(), e.getBlocks())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        if (!pistonOk(e.getBlock(), e.getBlocks())) {
            e.setCancelled(true);
        }
    }

    /** A claimed team's piston outside its claim may not move other players' base blocks. */
    private boolean pistonOk(Block piston, java.util.List<Block> moved) {
        if (!c.claimWorld(piston.getWorld().getName())) {
            return true;
        }
        OwnerId owner = boundPlacer(c.tracker.machinePlacer(piston), piston);
        if (owner == null) {
            return true;
        }
        long now = System.currentTimeMillis();
        for (Block b : moved) {
            if (c.ownerAt(b) != null) {
                continue; // claims are ProtectionListener's
            }
            Lookup l = lookup(b, now);
            if (c.raid.breakOutside(owner, c.teams::ownerOf, l.placed(), l.known(), l.baseBlock(), now) != Verdict.ALLOW) {
                return false;
            }
        }
        return true; // the head only moves into air or into a block that is in the moved list
    }

    // ------------------------------------------------------------------ entities of other players

    /** May a claimed player hurt, take from or break this entity outside claims? */
    private boolean entityRefused(Player p, Entity en) {
        Block at = en.getLocation().getBlock();
        if (!bound(p, at) || !ProtectionListener.protectedEntity(en)) {
            return false;
        }
        OwnerId actor = c.ownerOf(p);
        if (en instanceof Tameable t && t.isTamed() && t.getOwnerUniqueId() != null) {
            return !actor.equals(c.teams.ownerOf(t.getOwnerUniqueId())) && refuse(p, Verdict.DENY);
        }
        Placed placed = c.tracker.entityPlacer(en);
        if (placed != null) {
            return !actor.equals(c.teams.ownerOf(placed.placer())) && refuse(p, Verdict.DENY);
        }
        // villagers, animals and old frames in someone else's base
        return refuse(p, c.foreign.nearForeignBase(at.getWorld().getName(), at.getX(), at.getY(), at.getZ(), actor,
                System.currentTimeMillis()));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamageEntity(EntityDamageByEntityEvent e) {
        if (e.getEntity() instanceof Player) {
            return;
        }
        Player p = CombatListener.playerBehind(e.getDamager());
        if (p != null && entityRefused(p, e.getEntity())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (entityRefused(e.getPlayer(), e.getRightClicked())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (entityRefused(e.getPlayer(), e.getRightClicked())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHangingBreak(HangingBreakByEntityEvent e) {
        Player p = CombatListener.playerBehind(e.getRemover());
        if (p != null && entityRefused(p, e.getEntity())) {
            e.setCancelled(true);
        }
    }
}
