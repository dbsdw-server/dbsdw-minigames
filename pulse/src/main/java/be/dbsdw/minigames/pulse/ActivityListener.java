package be.dbsdw.minigames.pulse;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.FurnaceExtractEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/**
 * What players do, as counters and moments on their session. All handlers are MONITOR and only read the event, so
 * Pulse never changes the game. Commands are counted by their main name; the arguments of private-message
 * commands and anything password-like are never kept.
 */
final class ActivityListener implements Listener {
    private final Sessions sessions;
    private final Set<String> withSub;
    private final Set<String> ignored;
    private final Activity activity;
    /** Open custom menus and how many clicks they got, to spot menus closed without doing anything. */
    private final Map<UUID, AtomicInteger> menuClicks = new ConcurrentHashMap<>();

    /** Tells the sampler a player did something on purpose (not AFK). */
    interface Activity {
        void touched(UUID id);
    }

    ActivityListener(Sessions sessions, Set<String> withSub, Set<String> ignored, Activity activity) {
        this.sessions = sessions;
        this.withSub = withSub;
        this.ignored = ignored;
        this.activity = activity;
    }

    private Session of(Player p) {
        return sessions.get(p.getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player p = event.getPlayer();
        Session s = of(p);
        if (s == null) {
            return;
        }
        activity.touched(p.getUniqueId());
        String[] parts = Categories.split(event.getMessage());
        String label = Categories.clean(parts[0]);
        if (label.isEmpty() || Categories.SECRET_COMMANDS.contains(label) || ignored.contains(label)) {
            return;
        }
        String[] args = java.util.Arrays.copyOfRange(parts, 1, parts.length);
        Command command = Bukkit.getCommandMap().getCommand(parts[0].toLowerCase(Locale.ROOT));
        long now = System.currentTimeMillis();
        if (command == null) {
            s.count("cmdfail:unknown:" + label, 1);
            s.failedCommand(now, label);
            return;
        }
        String name = Categories.clean(command.getName());
        if (!command.testPermissionSilent(p)) {
            s.count("cmdfail:noperm:" + name, 1);
            s.failedCommand(now, name);
            return;
        }
        if (Categories.MESSAGE_COMMANDS.contains(name) || Categories.MESSAGE_COMMANDS.contains(label)) {
            s.count("msg", 1);
            if (args.length > 0 && !name.equals("r") && !name.equals("reply") && !name.equals("mail")) {
                Player to = Bukkit.getPlayerExact(args[0]);
                if (to != null && !to.equals(p)) {
                    s.messaged(to.getUniqueId(), to.getName());
                }
            }
            return;
        }
        if (event.isCancelled()) {
            return;
        }
        s.count(Categories.commandKey(name, args, withSub), 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Session s = of(event.getPlayer());
        if (s != null) {
            s.count("chat", 1);
            activity.touched(event.getPlayer().getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        Player p = event.getPlayer();
        Session s = of(p);
        if (s == null) {
            return;
        }
        int drops = 0;
        if (!event.getKeepInventory()) {
            for (ItemStack item : event.getDrops()) {
                drops += item == null ? 0 : item.getAmount();
            }
        }
        EntityDamageEvent last = p.getLastDamageCause();
        String cause = p.getKiller() != null ? "player" : last == null ? "unknown"
                : last.getCause().name().toLowerCase(Locale.ROOT);
        s.count("death", 1);
        s.count("death:" + cause, 1);
        s.death(System.currentTimeMillis(), cause, drops);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Session s = of(event.getPlayer());
        if (s != null) {
            s.count(Categories.breakKey(event.getBlock().getType()), 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        Session s = of(event.getPlayer());
        if (s != null) {
            s.count(Categories.placeKey(event.getBlockPlaced().getType()), 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (event.getWhoClicked() instanceof Player p && of(p) != null) {
            of(p).count("craft", Math.max(1, event.getRecipe().getResult().getAmount()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSmelt(FurnaceExtractEvent event) {
        Session s = of(event.getPlayer());
        if (s != null) {
            s.count("smelt", event.getItemAmount());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEnchant(EnchantItemEvent event) {
        Session s = of(event.getEnchanter());
        if (s != null) {
            s.count("enchant", 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAdvancement(PlayerAdvancementDoneEvent event) {
        String key = event.getAdvancement().getKey().getKey();
        Session s = of(event.getPlayer());
        if (s == null || key.startsWith("recipes/") || event.getAdvancement().getDisplay() == null) {
            return;
        }
        s.count("advancement", 1);
        s.moment(System.currentTimeMillis(), "advancement", key);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorld(PlayerChangedWorldEvent event) {
        Session s = of(event.getPlayer());
        if (s != null) {
            s.count("world:" + event.getPlayer().getWorld().getEnvironment().name().toLowerCase(Locale.ROOT), 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        Session s = of(event.getPlayer());
        if (s != null && event.getCause() != PlayerTeleportEvent.TeleportCause.UNKNOWN) {
            s.count("tp:" + event.getCause().name().toLowerCase(Locale.ROOT), 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPvp(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player attacker && event.getEntity() instanceof Player) {
            Session s = of(attacker);
            if (s != null) {
                s.count("pvp_hit", 1);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPack(PlayerResourcePackStatusEvent event) {
        Session s = of(event.getPlayer());
        if (s != null) {
            s.count("pack:" + event.getStatus().name().toLowerCase(Locale.ROOT), 1);
        }
    }

    // ---------------------------------------------------------------- custom menus (plugin inventories)
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player p) || of(p) == null) {
            return;
        }
        String menu = menuName(event.getInventory().getHolder(false));
        if (menu != null) {
            of(p).count("menu:" + menu, 1);
            menuClicks.put(p.getUniqueId(), new AtomicInteger());
            activity.touched(p.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClick(InventoryClickEvent event) {
        AtomicInteger clicks = menuClicks.get(event.getWhoClicked().getUniqueId());
        if (clicks != null) {
            clicks.incrementAndGet();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        AtomicInteger clicks = menuClicks.remove(event.getPlayer().getUniqueId());
        if (clicks != null && clicks.get() == 0 && event.getPlayer() instanceof Player p && of(p) != null) {
            of(p).count("menu_empty", 1);
        }
    }

    /** A plugin's own menu (holder class outside Bukkit and the server), as a short name; null otherwise. */
    static String menuName(InventoryHolder holder) {
        if (holder == null) {
            return null;
        }
        String cls = holder.getClass().getName();
        if (cls.startsWith("org.bukkit") || cls.startsWith("net.minecraft") || cls.startsWith("io.papermc")
                || cls.startsWith("com.destroystokyo") || holder instanceof org.bukkit.entity.Entity
                || holder instanceof org.bukkit.block.BlockState || holder instanceof org.bukkit.block.DoubleChest) {
            return null;
        }
        String simple = holder.getClass().getSimpleName();
        if (simple.isEmpty()) {
            simple = cls.substring(cls.lastIndexOf('.') + 1);
        }
        return simple.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "").replaceAll("(menu|holder|gui)$", "");
    }
}
