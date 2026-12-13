package be.dbsdw.minigames.claims;

import be.dbsdw.minigames.claims.ClaimRules.Act;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.Animals;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Vehicle;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFertilizeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketEntityEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerShearEntityEvent;
import org.bukkit.event.player.PlayerTakeLecternBookEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.BlockInventoryHolder;
import org.bukkit.inventory.DoubleChestInventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.projectiles.ProjectileSource;

/**
 * Protection inside claimed chunks. Only the claim's own team may change anything there; the team it is fighting may
 * break, place, open and use things while the fight lasts. Explosions, fire, liquids, pistons, hoppers, dispensers and
 * mobs from outside can't touch a claim. Walking through a claim is always allowed.
 */
final class ProtectionListener implements Listener {
    private static final Set<String> PROTECTED_ENTITIES = Set.of("ARMOR_STAND", "ITEM_FRAME", "GLOW_ITEM_FRAME",
            "PAINTING", "LEASH_KNOT", "END_CRYSTAL", "MINECART", "VILLAGER", "WANDERING_TRADER", "IRON_GOLEM",
            "SNOW_GOLEM", "ALLAY", "COW", "MOOSHROOM", "PIG", "SHEEP", "CHICKEN", "HORSE", "DONKEY", "MULE",
            "SKELETON_HORSE", "ZOMBIE_HORSE", "LLAMA", "TRADER_LLAMA", "CAT", "OCELOT", "WOLF", "PARROT", "FOX",
            "RABBIT", "BEE", "GOAT", "FROG", "TADPOLE", "AXOLOTL", "TURTLE", "PANDA", "POLAR_BEAR", "CAMEL", "SNIFFER",
            "ARMADILLO", "STRIDER", "COD", "SALMON", "TROPICAL_FISH", "PUFFERFISH", "SQUID", "GLOW_SQUID", "DOLPHIN",
            "HAPPY_GHAST", "MANNEQUIN", "COPPER_GOLEM", "NAUTILUS");
    private static final Set<String> WORLD_ITEMS = Set.of("BONE_MEAL", "ARMOR_STAND", "END_CRYSTAL", "FIRE_CHARGE",
            "FLINT_AND_STEEL", "SHEARS", "HONEYCOMB", "BRUSH", "ITEM_FRAME", "GLOW_ITEM_FRAME", "PAINTING", "LEAD",
            "INK_SAC", "GLOW_INK_SAC", "MINECART", "WATER_BUCKET", "LAVA_BUCKET", "POWDER_SNOW_BUCKET", "BUCKET",
            "GLASS_BOTTLE", "POTION", "SPLASH_POTION", "WIND_CHARGE", "GLOWSTONE", "NAME_TAG", "SADDLE");

    private final Claims c;

    ProtectionListener(Claims claims) {
        this.c = claims;
    }

    // ------------------------------------------------------------------ pure rules

    /** Something moves from a chunk owned by {@code from} into one owned by {@code to}: only when {@code to} is a
     * different claim than the source's. */
    static boolean crossesInto(OwnerId from, OwnerId to) {
        return to != null && !to.equals(from);
    }

    /** A piston in a chunk of {@code piston} moves a block from a chunk of {@code from} into one of {@code to}. */
    static boolean pistonAllowed(OwnerId piston, OwnerId from, OwnerId to) {
        return (from == null || from.equals(piston)) && (to == null || to.equals(piston));
    }

    static boolean protectedEntity(String type) {
        return PROTECTED_ENTITIES.contains(type) || type.endsWith("_BOAT") || type.endsWith("_RAFT")
                || type.endsWith("_MINECART");
    }

    static boolean protectedEntity(Entity e) {
        if (e instanceof Player || e instanceof Enemy) {
            return false;
        }
        return protectedEntity(e.getType().name()) || e instanceof Animals || e instanceof Hanging
                || e instanceof ArmorStand || e instanceof Vehicle || e instanceof Tameable;
    }

    /** Items that change blocks or entities when used on them. */
    static boolean worldItem(String material) {
        return WORLD_ITEMS.contains(material) || material.endsWith("_HOE") || material.endsWith("_AXE")
                || material.endsWith("_SHOVEL") || material.endsWith("_SPAWN_EGG") || material.endsWith("_DYE")
                || material.endsWith("_BOAT") || material.endsWith("_RAFT") || material.endsWith("_MINECART")
                || material.endsWith("_BUCKET") || material.endsWith("_HARNESS");
    }

    /** Paper deprecates isInteractable as imprecise (a stair "interacts" without doing anything); for a claim being
     * too careful is fine: outsiders get nothing from right-clicking a claimed stair anyway. */
    @SuppressWarnings("deprecation")
    private static boolean interactable(Block b) {
        return b.getType().isInteractable();
    }

    // ------------------------------------------------------------------ players changing blocks

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (!c.allowedIn(e.getPlayer(), e.getBlock(), Act.BREAK)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (e instanceof BlockMultiPlaceEvent multi) {
            for (BlockState s : multi.getReplacedBlockStates()) {
                if (!c.allowedIn(e.getPlayer(), s.getBlock(), Act.PLACE)) {
                    e.setCancelled(true);
                    return;
                }
            }
        }
        if (!c.allowedIn(e.getPlayer(), e.getBlockPlaced(), Act.PLACE)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) {
        Block target = e.getBlockClicked().getRelative(e.getBlockFace());
        if (!c.allowedIn(e.getPlayer(), target, Act.BUCKET) || !c.allowedIn(e.getPlayer(), e.getBlockClicked(), Act.BUCKET)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        if (!c.allowedIn(e.getPlayer(), e.getBlockClicked(), Act.BUCKET)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketEntity(PlayerBucketEntityEvent e) {
        if (!c.allowedIn(e.getPlayer(), e.getEntity().getLocation().getBlock(), Act.ENTITY)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSign(SignChangeEvent e) {
        if (!c.allowedIn(e.getPlayer(), e.getBlock(), Act.INTERACT)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLectern(PlayerTakeLecternBookEvent e) {
        if (!c.allowedIn(e.getPlayer(), e.getLectern().getBlock(), Act.CONTAINER)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null) {
            return;
        }
        Player p = e.getPlayer();
        if (e.getAction() == Action.PHYSICAL) {
            // farmland, pressure plates, tripwires, turtle eggs, big dripleaf
            if (c.ownerAt(b) != null && !c.allowedIn(p, b, Act.INTERACT)) {
                e.setCancelled(true);
            }
            return;
        }
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK && e.getAction() != Action.LEFT_CLICK_BLOCK) {
            return;
        }
        OwnerId owner = c.ownerAt(b);
        Block front = e.getBlockFace() == null ? b : b.getRelative(e.getBlockFace());
        OwnerId frontOwner = c.ownerAt(front);
        if (owner == null && frontOwner == null) {
            return;
        }
        if (e.getAction() == Action.LEFT_CLICK_BLOCK) {
            // punching out fire, hitting a note block, dragon egg
            Material t = front.getType();
            if ((t == Material.FIRE || t == Material.SOUL_FIRE) && !c.allowedIn(p, front, Act.BREAK)) {
                e.setCancelled(true);
            } else if ((b.getType() == Material.DRAGON_EGG || b.getType() == Material.NOTE_BLOCK)
                    && !c.allowedIn(p, b, Act.INTERACT)) {
                e.setCancelled(true);
            }
            return;
        }
        String type = b.getType().name();
        if (owner != null && (RaidRules.isContainer(type) || b.getState(false) instanceof InventoryHolder)) {
            if (!c.allowedIn(p, b, Act.CONTAINER)) {
                e.setUseInteractedBlock(Event.Result.DENY);
                e.setUseItemInHand(Event.Result.DENY);
                return;
            }
        } else if (owner != null && interactable(b) && !c.allowedIn(p, b, Act.INTERACT)) {
            e.setUseInteractedBlock(Event.Result.DENY);
            if (e.getItem() == null || !e.getItem().getType().isEdible()) {
                e.setUseItemInHand(Event.Result.DENY);
            }
            return;
        }
        if (e.getItem() != null && worldItem(e.getItem().getType().name())) {
            Block target = owner != null ? b : front;
            if (!c.allowedIn(p, target, Act.PLACE)) {
                e.setUseItemInHand(Event.Result.DENY);
                e.setUseInteractedBlock(Event.Result.DENY);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent e) {
        if (!(e.getPlayer() instanceof Player p)) {
            return;
        }
        for (Block b : blocksOf(e.getInventory().getHolder(false))) {
            if (!c.allowedIn(p, b, Act.CONTAINER)) {
                e.setCancelled(true);
                return;
            }
        }
    }

    static java.util.List<Block> blocksOf(InventoryHolder holder) {
        if (holder instanceof org.bukkit.block.DoubleChest dc) {
            java.util.List<Block> out = new java.util.ArrayList<>(2);
            if (dc.getLeftSide(false) instanceof BlockInventoryHolder l) {
                out.add(l.getBlock());
            }
            if (dc.getRightSide(false) instanceof BlockInventoryHolder r) {
                out.add(r.getBlock());
            }
            return out;
        }
        if (holder instanceof BlockInventoryHolder bh) {
            return java.util.List.of(bh.getBlock());
        }
        return java.util.List.of();
    }

    // ------------------------------------------------------------------ entities

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        Entity en = e.getRightClicked();
        if (protectedEntity(en) && !c.allowedIn(e.getPlayer(), en.getLocation().getBlock(), Act.ENTITY)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (!c.allowedIn(e.getPlayer(), e.getRightClicked().getLocation().getBlock(), Act.ENTITY)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onShear(PlayerShearEntityEvent e) {
        if (!c.allowedIn(e.getPlayer(), e.getEntity().getLocation().getBlock(), Act.ENTITY)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent e) {
        if (e.getPlayer() != null && !c.allowedIn(e.getPlayer(), e.getBlock(), Act.PLACE)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent e) {
        if (e.getPlayer() != null && !c.allowedIn(e.getPlayer(), e.getEntity().getLocation().getBlock(), Act.PLACE)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamageEntity(EntityDamageByEntityEvent e) {
        Entity victim = e.getEntity();
        if (victim instanceof Player || !protectedEntity(victim) || c.ownerAt(victim.getLocation()) == null) {
            return;
        }
        Player attacker = CombatListener.playerBehind(e.getDamager());
        if (attacker == null) {
            if (victim instanceof Hanging || victim instanceof ArmorStand || victim instanceof Vehicle) {
                e.setCancelled(true); // a mob or explosion breaking frames, stands and boats in a claim
            }
            return;
        }
        if (!c.allowedIn(attacker, victim.getLocation().getBlock(), Act.ENTITY)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamageByBlockOrExplosion(EntityDamageEvent e) {
        if (e instanceof EntityDamageByEntityEvent) {
            return;
        }
        Entity victim = e.getEntity();
        EntityDamageEvent.DamageCause cause = e.getCause();
        if ((cause == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION || cause == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION)
                && (victim instanceof ArmorStand || victim instanceof Hanging || victim instanceof Vehicle)
                && c.ownerAt(victim.getLocation()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHangingBreak(HangingBreakEvent e) {
        if (c.ownerAt(e.getEntity().getLocation()) == null) {
            return;
        }
        if (e instanceof HangingBreakByEntityEvent be) {
            Player p = CombatListener.playerBehind(be.getRemover());
            if (p != null) {
                if (!c.allowedIn(p, e.getEntity().getLocation().getBlock(), Act.ENTITY)) {
                    e.setCancelled(true);
                }
                return;
            }
        }
        if (e.getCause() == HangingBreakEvent.RemoveCause.EXPLOSION || e.getCause() == HangingBreakEvent.RemoveCause.ENTITY) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVehicleDestroy(VehicleDestroyEvent e) {
        Player p = CombatListener.playerBehind(e.getAttacker());
        if (p != null) {
            if (!c.allowedIn(p, e.getVehicle().getLocation().getBlock(), Act.ENTITY)) {
                e.setCancelled(true);
            }
        } else if (e.getAttacker() != null && c.ownerAt(e.getVehicle().getLocation()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFish(PlayerFishEvent e) {
        Entity caught = e.getCaught();
        if (e.getState() == PlayerFishEvent.State.CAUGHT_ENTITY && caught != null && protectedEntity(caught)
                && !c.allowedIn(e.getPlayer(), caught.getLocation().getBlock(), Act.ENTITY)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onProjectileHit(ProjectileHitEvent e) {
        Block b = e.getHitBlock();
        if (b == null || c.ownerAt(b) == null) {
            return;
        }
        // arrows break decorated pots and chorus flowers, light TNT and candles, press buttons; wind charges flip doors
        Projectile pr = e.getEntity();
        ProjectileSource src = pr.getShooter();
        if (src instanceof Player p) {
            if (!c.allowedIn(p, b, Act.BREAK)) {
                e.setCancelled(true);
            }
        } else if (pr.getType().name().contains("WIND_CHARGE")) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ the world acting on claims

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> c.ownerAt(b) != null);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> c.ownerAt(b) != null);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        OwnerId owner = c.ownerAt(e.getBlock());
        if (owner == null) {
            return;
        }
        Player p = e.getPlayer();
        if (p != null) {
            if (!c.allowedIn(p, e.getBlock(), Act.FIRE)) {
                e.setCancelled(true);
            }
            return;
        }
        if (e.getCause() == BlockIgniteEvent.IgniteCause.SPREAD || e.getCause() == BlockIgniteEvent.IgniteCause.LAVA
                || e.getCause() == BlockIgniteEvent.IgniteCause.LIGHTNING || e.getCause() == BlockIgniteEvent.IgniteCause.FIREBALL
                || e.getCause() == BlockIgniteEvent.IgniteCause.EXPLOSION || e.getCause() == BlockIgniteEvent.IgniteCause.ARROW
                || e.getCause() == BlockIgniteEvent.IgniteCause.ENDER_CRYSTAL) {
            e.setCancelled(true);
        } else if (e.getIgnitingBlock() != null && crossesInto(c.ownerAt(e.getIgnitingBlock()), owner)) {
            e.setCancelled(true); // a dispenser outside lighting something inside
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (c.ownerAt(e.getBlock()) != null) {
            e.setCancelled(true); // claims don't burn down
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent e) {
        Material t = e.getNewState().getType();
        if ((t == Material.FIRE || t == Material.SOUL_FIRE) && c.ownerAt(e.getBlock()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        if (crossesInto(c.ownerAt(e.getBlock()), c.ownerAt(e.getToBlock()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        if (!pistonOk(e.getBlock(), e.getBlocks(), e.getDirection())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        if (!pistonOk(e.getBlock(), e.getBlocks(), e.getDirection())) {
            e.setCancelled(true);
        }
    }

    private boolean pistonOk(Block piston, java.util.List<Block> moved, BlockFace dir) {
        OwnerId po = c.ownerAt(piston);
        Block head = piston.getRelative(piston.getBlockData() instanceof Directional d ? d.getFacing() : dir);
        if (!pistonAllowed(po, po, c.ownerAt(head))) {
            return false;
        }
        for (Block b : moved) {
            if (!pistonAllowed(po, c.ownerAt(b), c.ownerAt(b.getRelative(dir)))) {
                return false;
            }
        }
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMoveItem(InventoryMoveItemEvent e) {
        OwnerId from = holderOwner(e.getSource().getHolder(false), e.getSource().getLocation());
        if (from == null) {
            return;
        }
        OwnerId to = holderOwner(e.getDestination().getHolder(false), e.getDestination().getLocation());
        if (!from.equals(to)) {
            e.setCancelled(true); // a hopper (or hopper minecart) outside pulling from a claimed container
        }
    }

    private OwnerId holderOwner(InventoryHolder holder, org.bukkit.Location fallback) {
        if (holder instanceof Entity en) {
            return c.ownerAt(en.getLocation());
        }
        if (holder instanceof org.bukkit.block.DoubleChest dc) {
            return c.ownerAt(dc.getLocation());
        }
        if (holder instanceof BlockInventoryHolder bh) {
            return c.ownerAt(bh.getBlock());
        }
        return c.ownerAt(fallback);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDispense(BlockDispenseEvent e) {
        Block d = e.getBlock();
        if (!(d.getBlockData() instanceof Directional dir)) {
            return;
        }
        if (crossesInto(c.ownerAt(d), c.ownerAt(d.getRelative(dir.getFacing())))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent e) {
        Entity en = e.getEntity();
        OwnerId owner = c.ownerAt(e.getBlock());
        if (owner == null) {
            return;
        }
        if (en instanceof Player p) {
            if (!c.allowedIn(p, e.getBlock(), Act.BREAK)) {
                e.setCancelled(true);
            }
            return;
        }
        if (en instanceof org.bukkit.entity.FallingBlock) {
            return; // sand and gravel settling (a falling block from outside lands as a block: harmless)
        }
        if (en instanceof Projectile pr) {
            Player p = pr.getShooter() instanceof Player sp ? sp : null;
            if (p == null || !c.allowedIn(p, e.getBlock(), Act.BREAK)) {
                e.setCancelled(true);
            }
            return;
        }
        String type = en.getType().name();
        // sheep eating grass, villagers farming and snow golems are part of a base's life; the rest only destroys
        if (!(type.equals("SHEEP") || type.equals("VILLAGER") || type.equals("SNOW_GOLEM") || type.equals("BEE")
                || type.equals("TURTLE") || type.equals("ALLAY") || type.equals("COPPER_GOLEM"))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGrow(StructureGrowEvent e) {
        OwnerId base = c.ownerAt(e.getLocation());
        Player p = e.getPlayer();
        OwnerId actor = p == null ? base : c.ownerOf(p);
        e.getBlocks().removeIf(s -> {
            OwnerId o = c.ownerAt(s.getBlock());
            return o != null && !o.equals(actor) && !(p != null && c.bypassing(p));
        });
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFertilize(BlockFertilizeEvent e) {
        Player p = e.getPlayer();
        OwnerId actor = p == null ? c.ownerAt(e.getBlock()) : c.ownerOf(p);
        e.getBlocks().removeIf(s -> {
            OwnerId o = c.ownerAt(s.getBlock());
            return o != null && !o.equals(actor) && !(p != null && c.bypassing(p));
        });
    }
}
