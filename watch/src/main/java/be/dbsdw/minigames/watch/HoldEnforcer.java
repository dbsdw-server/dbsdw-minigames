package be.dbsdw.minigames.watch;

import be.dbsdw.minigames.lang.LangMessages;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.DoubleChest;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.BlockInventoryHolder;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/**
 * What a held player can no longer do until staff review the case.
 *
 * <p>Survival: by cheat kind. Combat: back to spawn with a warning, no damage to other players. Movement: no elytra,
 * ender pearls or riptide. Packets/world: no containers, ender chest, item drops or pickups, no paying or selling.
 * Every hold: no teleport requests. Minigames: out of the game into the review box, only chat commands work.
 */
final class HoldEnforcer implements Listener {
    enum Mode { SURVIVAL, MINIGAMES }

    /** Teleport requests in every form EssentialsC and friends offer. */
    static final Set<String> TPA = Set.of("tpa", "tpahere", "tpaccept", "tpyes", "tpask", "tpaall", "tpall", "call",
            "etpa", "etpahere", "etpaccept", "etpyes", "etpask", "ecall", "tpto", "tprequest", "tpr", "rtp", "wild",
            "randomtp", "ertp");
    /** Moving items or money to someone else. */
    static final Set<String> TRADE = Set.of("pay", "epay", "sell", "sellall", "sellhand", "esell", "ah", "auction",
            "auctionhouse", "trade", "ec", "eec", "echest", "enderchest", "eenderchest", "endersee", "pv", "vault",
            "playervault", "chest", "backpack", "bp");
    /** In the review box only talking is allowed. */
    static final Set<String> BOX_ALLOWED = Set.of("msg", "tell", "w", "whisper", "r", "reply", "m", "help", "rules",
            "discord", "lang", "language", "taal");

    private final WatchPlugin plugin;
    private final Holds holds;
    private final LangMessages messages;
    private volatile Mode mode;
    private volatile Location spawn;
    private volatile Location box;

    HoldEnforcer(WatchPlugin plugin, Holds holds, LangMessages messages) {
        this.plugin = plugin;
        this.holds = holds;
        this.messages = messages;
    }

    void configure(ConfigurationSection config) {
        mode = "minigames".equalsIgnoreCase(config == null ? "" : config.getString("mode", "survival"))
                ? Mode.MINIGAMES : Mode.SURVIVAL;
        spawn = location(config == null ? null : config.getConfigurationSection("spawn"));
        box = location(config == null ? null : config.getConfigurationSection("box"));
        if (mode == Mode.MINIGAMES) {
            if (box == null) {
                plugin.getLogger().warning("hold.mode is minigames but hold.box is not set: held players stay in the lobby");
            } else {
                buildBox(box);
            }
        }
    }

    Mode mode() {
        return mode;
    }

    static Location location(ConfigurationSection s) {
        if (s == null) {
            return null;
        }
        World world = Bukkit.getWorld(s.getString("world", ""));
        return world == null ? null : new Location(world, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"),
                (float) s.getDouble("yaw"), 0);
    }

    /** A glass room of 5x4x5 inside, lit, around {@code center} (the floor block is under it). Idempotent. */
    private void buildBox(Location center) {
        Bukkit.getRegionScheduler().execute(plugin, center, () -> {
            World w = center.getWorld();
            int cx = center.getBlockX(), cy = center.getBlockY(), cz = center.getBlockZ();
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    for (int dy = -1; dy <= 4; dy++) {
                        boolean shell = Math.abs(dx) == 3 || Math.abs(dz) == 3 || dy == -1 || dy == 4;
                        Material m;
                        if (!shell) {
                            m = Material.AIR;
                        } else if (dy == -1) {
                            m = (dx + dz) % 2 == 0 ? Material.POLISHED_DEEPSLATE : Material.DEEPSLATE_TILES;
                        } else if (dy == 4 && dx == 0 && dz == 0) {
                            m = Material.SEA_LANTERN;
                        } else {
                            m = Material.TINTED_GLASS;
                        }
                        var block = w.getBlockAt(cx + dx, cy + dy, cz + dz);
                        if (block.getType() != m) {
                            block.setType(m, false);
                        }
                    }
                }
            }
            for (int[] c : new int[][] {{-2, -2}, {2, -2}, {-2, 2}, {2, 2}}) {
                var block = w.getBlockAt(cx + c[0], cy + 3, cz + c[1]);
                if (block.getType() != Material.LIGHT) {
                    block.setType(Material.LIGHT, false);
                }
            }
            plugin.getLogger().info("Review box ready at " + cx + " " + cy + " " + cz + " in " + w.getName());
        });
    }

    /** A hold started or widened; runs on the player's thread. */
    void apply(Hold hold, boolean fresh) {
        Player player = Bukkit.getPlayer(hold.id());
        if (player != null) {
            player.getScheduler().run(plugin, t -> applyNow(player, hold, fresh), null);
        }
    }

    private void applyNow(Player player, Hold hold, boolean fresh) {
        if (mode == Mode.MINIGAMES) {
            if (CoreHolds.present()) {
                CoreHolds.hold(player);
            }
            toBox(player);
            player.showTitle(Title.title(messages.get(player, "hold.box.title"),
                    messages.get(player, "hold.box.subtitle"),
                    Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(5), Duration.ofSeconds(1))));
            player.sendMessage(messages.get(player, "hold.box.chat"));
            return;
        }
        if (fresh) {
            player.sendMessage(messages.get(player, "hold.survival.header"));
            for (HoldKind kind : hold.kinds()) {
                player.sendMessage(messages.get(player, "hold.survival." + kind.key()));
            }
            player.sendMessage(messages.get(player, "hold.survival.footer"));
            player.showTitle(Title.title(messages.get(player, "hold.survival.title"),
                    messages.get(player, "hold.survival.subtitle"),
                    Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(4), Duration.ofSeconds(1))));
        } else {
            player.sendMessage(messages.get(player, "hold.survival.reminder"));
        }
        if (player.isGliding() && hold.has(HoldKind.MOVEMENT)) {
            player.setGliding(false);
        }
        if (fresh && (hold.has(HoldKind.COMBAT) || (hold.trip() && hold.has(HoldKind.MOVEMENT)))) {
            Location to = spawn != null ? spawn : Bukkit.getWorlds().getFirst().getSpawnLocation().add(0.5, 0, 0.5);
            player.teleportAsync(to).thenAccept(ok -> {
                if (ok) {
                    player.sendMessage(messages.get(player, "hold.survival.to-spawn"));
                }
            });
        }
    }

    private void toBox(Player player) {
        if (box == null) {
            return;
        }
        player.getInventory().clear();
        player.setGameMode(GameMode.ADVENTURE);
        player.setAllowFlight(false);
        player.setFlying(false);
        player.teleportAsync(box.clone().add(0.5, 0, 0.5));
    }

    /** The hold ended (Deny, staff release): the player plays normally again. */
    void released(UUID id) {
        Player player = Bukkit.getPlayer(id);
        if (player == null) {
            return;
        }
        player.getScheduler().run(plugin, t -> {
            if (mode == Mode.MINIGAMES && CoreHolds.present()) {
                CoreHolds.release(player);
            }
            player.sendMessage(messages.get(player, "hold.released"));
        }, null);
    }

    private Hold held(Entity entity) {
        return entity instanceof Player p ? holds.get(p.getUniqueId()) : null;
    }

    private void deny(Player player, String key) {
        player.sendActionBar(messages.get(player, key));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoin(PlayerJoinEvent event) {
        Hold hold = holds.get(event.getPlayer().getUniqueId());
        if (hold != null) {
            // after the lobby put them in place; a rejoin changes nothing
            Player player = event.getPlayer();
            player.getScheduler().runDelayed(plugin, t -> applyNow(player, hold, false), null, 5);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Hold hold = held(event.getPlayer());
        if (hold == null) {
            return;
        }
        String label = command(event.getMessage());
        boolean blocked;
        if (mode == Mode.MINIGAMES) {
            blocked = !BOX_ALLOWED.contains(label);
        } else {
            blocked = TPA.contains(label) || (hold.has(HoldKind.PACKET) && TRADE.contains(label));
        }
        if (blocked) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(messages.get(event.getPlayer(), "hold.blocked.command",
                    Placeholder.unparsed("command", "/" + label)));
        }
    }

    /** The command's label without slash or namespace, lower case: {@code /essentials:TPA x} -> {@code tpa}. */
    static String command(String message) {
        String m = message.startsWith("/") ? message.substring(1) : message;
        int space = m.indexOf(' ');
        String label = (space < 0 ? m : m.substring(0, space)).toLowerCase(Locale.ROOT);
        int colon = label.indexOf(':');
        return colon < 0 ? label : label.substring(colon + 1);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        Entity damager = event.getDamager();
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            damager = shooter;
        }
        Hold hold = held(damager);
        if (hold != null && (hold.has(HoldKind.COMBAT) || mode == Mode.MINIGAMES)) {
            event.setCancelled(true);
            deny((Player) damager, "hold.blocked.pvp");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGlide(EntityToggleGlideEvent event) {
        Hold hold = held(event.getEntity());
        if (hold != null && event.isGliding() && hold.has(HoldKind.MOVEMENT)) {
            event.setCancelled(true);
            deny((Player) event.getEntity(), "hold.blocked.glide");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPearl(ProjectileLaunchEvent event) {
        if (event.getEntity() instanceof EnderPearl pearl && pearl.getShooter() instanceof Player player) {
            Hold hold = holds.get(player.getUniqueId());
            if (hold != null && hold.has(HoldKind.MOVEMENT)) {
                event.setCancelled(true);
                deny(player, "hold.blocked.pearl");
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRiptide(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        ItemStack item = event.getItem();
        Hold hold = holds.get(event.getPlayer().getUniqueId());
        if (hold != null && hold.has(HoldKind.MOVEMENT) && item != null && item.getType() == Material.TRIDENT
                && item.containsEnchantment(Enchantment.RIPTIDE)) {
            event.setCancelled(true);
            deny(event.getPlayer(), "hold.blocked.pearl");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        Hold hold = held(event.getPlayer());
        if (hold == null || !hold.has(HoldKind.PACKET) || !storage(event)) {
            return;
        }
        event.setCancelled(true);
        deny((Player) event.getPlayer(), "hold.blocked.container");
    }

    /** A real storage (chest, barrel, shulker, ender chest, chest minecart, horse...), not a plugin menu. */
    private static boolean storage(InventoryOpenEvent event) {
        if (event.getInventory().getType() == InventoryType.ENDER_CHEST) {
            return true;
        }
        InventoryHolder holder = event.getInventory().getHolder(false);
        return holder instanceof BlockInventoryHolder || holder instanceof DoubleChest
                || (holder instanceof Entity && !(holder instanceof HumanEntity));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        Hold hold = holds.get(event.getPlayer().getUniqueId());
        if (hold != null && (hold.has(HoldKind.PACKET) || mode == Mode.MINIGAMES)) {
            event.setCancelled(true);
            deny(event.getPlayer(), "hold.blocked.drop");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        Hold hold = held(event.getEntity());
        if (hold != null && (hold.has(HoldKind.PACKET) || mode == Mode.MINIGAMES)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (mode != Mode.MINIGAMES || box == null || !event.hasChangedBlock()) {
            return;
        }
        Player player = event.getPlayer();
        if (!holds.held(player.getUniqueId())) {
            return;
        }
        Location to = event.getTo();
        if (to.getWorld() != box.getWorld() || to.distanceSquared(box) > 25) {
            player.teleportAsync(box.clone().add(0.5, 0, 0.5));
        }
    }
}
