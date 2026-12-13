package be.dbsdw.minigames.claims;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.RespawnAnchor;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LightningStrike;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.entity.AreaEffectCloudApplyEvent;
import org.bukkit.event.entity.EntityCombustByEntityEvent;
import org.bukkit.event.entity.EntityDamageByBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.projectiles.ProjectileSource;

/**
 * Fighting. A claimed player can't hit first: every way of hurting another player (hits, arrows, tridents, potions,
 * wolves, fishing rods, fire, lava, TNT, crystals, anchors, beds) is cancelled unless that player hit them within 30 s
 * or they are already fighting. A fight starts when both sides hit; it opens the claimed side's base to the other team
 * and blocks escape commands; logging out during it kills. The King (Kill the King event) is fair game for everyone.
 */
final class CombatListener implements Listener {
    private static final long BLAME_MS = 3_000;
    private static final double NEAR = 8.0;

    private final Claims c;
    private final Set<String> blockedCommands;
    private final long window;
    /** Until when a player personally took part in a fight (both sides hit). */
    private final Map<UUID, Long> fighting = new ConcurrentHashMap<>();
    private final Map<UUID, ScheduledTask> bars = new ConcurrentHashMap<>();
    /** Who set off an explosion we can't trace through the API (crystal hit, anchor, bed), briefly. */
    private final Map<UUID, Blame> crystalBlame = new ConcurrentHashMap<>();
    private final Map<String, Blame> blockBlame = new ConcurrentHashMap<>();

    private record Blame(UUID player, long until) {}

    CombatListener(Claims claims, Set<String> blockedCommands, long windowMillis) {
        this.c = claims;
        this.blockedCommands = Set.copyOf(blockedCommands);
        this.window = windowMillis;
    }

    // ------------------------------------------------------------------ pure helpers

    /** Whether a command line is one of the blocked commands ({@code home}, or {@code claim escape}), namespaced or not. */
    static boolean blocked(String line, Set<String> blocked) {
        String s = line.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("/")) {
            s = s.substring(1);
        }
        String[] parts = s.trim().split("\\s+");
        if (parts.length == 0 || parts[0].isEmpty()) {
            return false;
        }
        String label = parts[0];
        int colon = label.indexOf(':');
        if (colon >= 0) {
            label = label.substring(colon + 1);
        }
        String withSub = parts.length > 1 ? label + " " + parts[1] : label;
        return blocked.contains(label) || blocked.contains(withSub);
    }

    /** The player behind a damaging entity: the shooter, the owner of a pet, who lit the TNT, who threw the potion. */
    static Player playerBehind(Entity damager) {
        if (damager == null) {
            return null;
        }
        if (damager instanceof Player p) {
            return p;
        }
        if (damager instanceof Projectile pr) {
            ProjectileSource s = pr.getShooter();
            return s instanceof Player p ? p : null;
        }
        if (damager instanceof Tameable t && t.isTamed() && t.getOwner() instanceof Player p) {
            return p;
        }
        if (damager instanceof TNTPrimed tnt) {
            return playerBehind(tnt.getSource());
        }
        if (damager instanceof AreaEffectCloud cloud) {
            return cloud.getSource() instanceof Player p ? p : null;
        }
        if (damager instanceof LightningStrike ls) {
            return ls.getCausingPlayer();
        }
        return null;
    }

    private Player resolve(Entity damager, long now) {
        Player p = playerBehind(damager);
        if (p == null && damager instanceof EnderCrystal crystal) {
            Blame b = crystalBlame.get(crystal.getUniqueId());
            if (b != null && now < b.until()) {
                p = damager.getServer().getPlayer(b.player());
            }
        }
        return p;
    }

    private static String blockKey(Location l) {
        return l.getWorld().getName() + ":" + l.getBlockX() + ":" + l.getBlockY() + ":" + l.getBlockZ();
    }

    boolean fightingPersonally(Player p, long now) {
        Long until = fighting.get(p.getUniqueId());
        return until != null && now < until && c.combat.anyCombat(c.ownerOf(p), now);
    }

    /** May {@code attacker} hurt {@code victim} now? The King and same-team cases are not ours to decide. */
    private boolean mayHurt(Player attacker, Player victim, long now) {
        if (attacker.equals(victim) || c.king(attacker) || c.king(victim)) {
            return true;
        }
        OwnerId a = c.ownerOf(attacker);
        OwnerId v = c.ownerOf(victim);
        if (a.equals(v)) {
            return true;
        }
        return c.combat.mayHit(a, c.book.status(a), v, now);
    }

    private void recordHit(Player attacker, Player victim, long now) {
        if (attacker.equals(victim) || c.king(attacker) || c.king(victim)) {
            return;
        }
        OwnerId a = c.ownerOf(attacker);
        OwnerId v = c.ownerOf(victim);
        if (a.equals(v)) {
            return;
        }
        c.combat.hit(a, v, now);
        if (c.combat.inCombat(a, v, now)) {
            markFighting(attacker, now);
            markFighting(victim, now);
        }
    }

    private void markFighting(Player p, long now) {
        fighting.put(p.getUniqueId(), now + window);
        bars.computeIfAbsent(p.getUniqueId(), id -> p.getScheduler().runAtFixedRate(c.plugin, t -> {
            long n = System.currentTimeMillis();
            if (!fightingPersonally(p, n)) {
                p.sendActionBar(net.kyori.adventure.text.Component.empty());
                bars.remove(p.getUniqueId());
                t.cancel();
                return;
            }
            long left = Math.max(1, (c.combat.combatLeft(c.ownerOf(p), n) + 999) / 1000);
            p.sendActionBar(c.messages.get(p, "combat.bar", Placeholder.unparsed("seconds", Long.toString(left))));
        }, () -> bars.remove(p.getUniqueId()), 1L, 20L));
    }

    private void refuse(Player attacker) {
        c.notice(attacker, "combat.cant-hit-first");
    }

    // ------------------------------------------------------------------ damage

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) {
            if (e.getEntity() instanceof EnderCrystal crystal && playerBehind(e.getDamager()) instanceof Player p) {
                crystalBlame.put(crystal.getUniqueId(), new Blame(p.getUniqueId(), System.currentTimeMillis() + BLAME_MS));
            }
            return;
        }
        long now = System.currentTimeMillis();
        Player attacker = resolve(e.getDamager(), now);
        if (attacker != null && !mayHurt(attacker, victim, now)) {
            e.setCancelled(true);
            refuse(attacker);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamageDone(EntityDamageByEntityEvent e) {
        if (e.getEntity() instanceof Player victim) {
            long now = System.currentTimeMillis();
            Player attacker = resolve(e.getDamager(), now);
            if (attacker != null) {
                recordHit(attacker, victim, now);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockDamage(EntityDamageByBlockEvent e) {
        if (!(e.getEntity() instanceof Player victim) || e.getCause() != EntityDamageEvent.DamageCause.BLOCK_EXPLOSION) {
            return;
        }
        long now = System.currentTimeMillis();
        Block src = e.getDamager();
        Blame b = src == null ? null : blockBlame.get(blockKey(src.getLocation()));
        if (b == null || now >= b.until()) {
            return;
        }
        Player attacker = victim.getServer().getPlayer(b.player());
        if (attacker != null && !mayHurt(attacker, victim, now)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCombust(EntityCombustByEntityEvent e) {
        if (e.getEntity() instanceof Player victim) {
            Player attacker = playerBehind(e.getCombuster());
            if (attacker != null && !mayHurt(attacker, victim, System.currentTimeMillis())) {
                e.setCancelled(true);
            }
        }
    }

    private static boolean harmful(Iterable<PotionEffect> effects) {
        for (PotionEffect pe : effects) {
            if (pe.getType().getEffectCategory() == org.bukkit.potion.PotionEffectType.Category.HARMFUL) {
                return true;
            }
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSplash(PotionSplashEvent e) {
        if (!(e.getEntity().getShooter() instanceof Player thrower) || !harmful(e.getPotion().getEffects())) {
            return;
        }
        long now = System.currentTimeMillis();
        for (LivingEntity le : e.getAffectedEntities()) {
            if (le instanceof Player victim && !victim.equals(thrower)) {
                if (!mayHurt(thrower, victim, now)) {
                    e.setIntensity(victim, 0);
                    refuse(thrower);
                } else {
                    recordHit(thrower, victim, now);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCloud(AreaEffectCloudApplyEvent e) {
        AreaEffectCloud cloud = e.getEntity();
        if (!(cloud.getSource() instanceof Player thrower)) {
            return;
        }
        java.util.List<PotionEffect> effects = new java.util.ArrayList<>(cloud.getCustomEffects());
        if (cloud.getBasePotionType() != null) {
            effects.addAll(cloud.getBasePotionType().getPotionEffects());
        }
        if (!harmful(effects)) {
            return;
        }
        long now = System.currentTimeMillis();
        e.getAffectedEntities().removeIf(le -> le instanceof Player victim && !victim.equals(thrower) && !mayHurt(thrower, victim, now));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFish(PlayerFishEvent e) {
        if (e.getState() == PlayerFishEvent.State.CAUGHT_ENTITY && e.getCaught() instanceof Player victim
                && !mayHurt(e.getPlayer(), victim, System.currentTimeMillis())) {
            e.setCancelled(true);
            refuse(e.getPlayer());
        }
    }

    // ------------------------------------------------------------------ hurting people with the world

    /** A claimed player may not use lava, fire or TNT within 8 blocks of someone they may not hit. */
    private boolean hurtsSomeone(Player p, Location at) {
        if (!c.status(p).bound() || c.bypassing(p)) {
            return false;
        }
        long now = System.currentTimeMillis();
        World w = at.getWorld();
        for (Player other : w.getPlayers()) {
            if (!other.equals(p) && other.getLocation().distanceSquared(at) <= NEAR * NEAR && !mayHurt(p, other, now)) {
                return true;
            }
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLava(PlayerBucketEmptyEvent e) {
        Material m = e.getBucket();
        if ((m == Material.LAVA_BUCKET || m == Material.POWDER_SNOW_BUCKET)
                && hurtsSomeone(e.getPlayer(), e.getBlockClicked().getRelative(e.getBlockFace()).getLocation())) {
            e.setCancelled(true);
            refuse(e.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFire(BlockIgniteEvent e) {
        if (e.getPlayer() != null && hurtsSomeone(e.getPlayer(), e.getBlock().getLocation())) {
            e.setCancelled(true);
            refuse(e.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTnt(TNTPrimeEvent e) {
        if (e.getPrimingEntity() != null && playerBehind(e.getPrimingEntity()) instanceof Player p
                && hurtsSomeone(p, e.getBlock().getLocation())) {
            e.setCancelled(true);
            refuse(p);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onExplosiveBlock(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || b == null) {
            return;
        }
        boolean anchor = b.getType() == Material.RESPAWN_ANCHOR && b.getWorld().getEnvironment() != World.Environment.NETHER
                && b.getBlockData() instanceof RespawnAnchor ra && (ra.getCharges() > 0 || e.getItem() != null);
        boolean bed = b.getType().name().endsWith("_BED") && b.getWorld().getEnvironment() != World.Environment.NORMAL;
        if (!anchor && !bed) {
            return;
        }
        Player p = e.getPlayer();
        if (hurtsSomeone(p, b.getLocation())) {
            e.setCancelled(true);
            refuse(p);
            return;
        }
        blockBlame.put(blockKey(b.getLocation()), new Blame(p.getUniqueId(), System.currentTimeMillis() + BLAME_MS));
    }

    // ------------------------------------------------------------------ the fight's end, quitting, commands

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        fighting.remove(p.getUniqueId());
        c.combat.died(c.ownerOf(p));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        if (blocked(e.getMessage(), blockedCommands) && fightingPersonally(p, System.currentTimeMillis())) {
            e.setCancelled(true);
            p.sendMessage(c.messages.get(p, "combat.no-escape"));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        long now = System.currentTimeMillis();
        ScheduledTask bar = bars.remove(p.getUniqueId());
        if (bar != null) {
            bar.cancel();
        }
        if (fightingPersonally(p, now) && !p.isDead() && p.getGameMode() != org.bukkit.GameMode.CREATIVE
                && p.getGameMode() != org.bukkit.GameMode.SPECTATOR) {
            fighting.remove(p.getUniqueId());
            p.setHealth(0);
            c.messages.broadcast(p.getServer().getOnlinePlayers(), "combat.logged-out", Placeholder.unparsed("player", p.getName()));
        }
        c.forget(p.getUniqueId());
    }

    /** Trim old blame entries (call every minute, any thread). */
    void trim() {
        long now = System.currentTimeMillis();
        crystalBlame.values().removeIf(b -> now >= b.until());
        blockBlame.values().removeIf(b -> now >= b.until());
        fighting.values().removeIf(u -> now >= u);
    }

    /** Staff cleared a player's combat. */
    void clear(Player p) {
        fighting.remove(p.getUniqueId());
        c.combat.clear(c.ownerOf(p));
    }

    boolean inCombat(Player p) {
        return fightingPersonally(p, System.currentTimeMillis());
    }
}
