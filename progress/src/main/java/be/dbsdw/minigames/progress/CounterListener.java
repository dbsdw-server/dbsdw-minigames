package be.dbsdw.minigames.progress;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.entity.ZombieVillager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.entity.EntityTameEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.inventory.BrewEvent;
import org.bukkit.event.inventory.FurnaceExtractEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerExpChangeEvent;
import org.bukkit.event.player.PlayerHarvestBlockEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.raid.RaidFinishEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.BrewerInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/** Counts what vanilla statistics do not (see {@link Counters}). Every handler only reads the event and hands off. */
final class CounterListener implements Listener {
    private final Counters counters;
    private final ProgressService service;
    private final NamespacedKey lastDay;
    private final ZoneId zone;
    /** Brewing stand (world:x:y:z) → the player who last opened it; a brew counts for them. */
    private final Map<String, UUID> brewers = new ConcurrentHashMap<>();

    CounterListener(Plugin plugin, Counters counters, ProgressService service, ZoneId zone) {
        this.counters = counters;
        this.service = service;
        this.lastDay = new NamespacedKey(plugin, "last_day");
        this.zone = zone;
    }

    private void add(Player player, String name, long amount) {
        counters.add(player, name, amount, () -> service.requestCheck(player));
    }

    private static String key(Material material) {
        return material.getKey().getKey();
    }

    private static String blockKey(Block block) {
        return block.getWorld().getName() + ":" + block.getX() + ":" + block.getY() + ":" + block.getZ();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        String today = LocalDate.now(zone).toString();
        String before = player.getPersistentDataContainer().get(lastDay, PersistentDataType.STRING);
        if (!today.equals(before)) {
            player.getPersistentDataContainer().set(lastDay, PersistentDataType.STRING, today);
            add(player, "days_played", 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (event.getInventory() instanceof BrewerInventory brewer && brewer.getLocation() != null
                && event.getPlayer() instanceof Player player) {
            brewers.put(blockKey(brewer.getLocation().getBlock()), player.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBrew(BrewEvent event) {
        UUID id = brewers.get(blockKey(event.getBlock()));
        Player player = id == null ? null : Bukkit.getPlayer(id);
        if (player == null) {
            return;
        }
        long potions = event.getResults().stream().filter(i -> i != null && !i.isEmpty()
                && (i.getType() == Material.POTION || i.getType() == Material.SPLASH_POTION
                || i.getType() == Material.LINGERING_POTION)).count();
        add(player, "brewed", potions);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSmelt(FurnaceExtractEvent event) {
        add(event.getPlayer(), "smelted/" + key(event.getItemType()), event.getItemAmount());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEnchant(EnchantItemEvent event) {
        Player player = event.getEnchanter();
        for (Enchantment enchantment : event.getEnchantsToAdd().keySet()) {
            add(player, "enchanted/" + enchantment.getKey().getKey(), 1);
        }
        add(player, "enchant_levels", event.getExpLevelCost());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAnvil(InventoryClickEvent event) {
        if (event.getInventory().getType() == InventoryType.ANVIL && event.getRawSlot() == 2
                && event.getCurrentItem() != null && !event.getCurrentItem().isEmpty()
                && event.getWhoClicked() instanceof Player player) {
            add(player, "items_repaired", 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (event.getBlock().getBlockData() instanceof Ageable crop && crop.getAge() == crop.getMaximumAge()
                && !Tag.SAPLINGS.isTagged(event.getBlock().getType())) {
            add(event.getPlayer(), "harvested/" + key(event.getBlock().getType()), 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHarvest(PlayerHarvestBlockEvent event) {
        add(event.getPlayer(), "harvested/" + key(event.getHarvestedBlock().getType()), 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (Tag.SAPLINGS.isTagged(event.getBlockPlaced().getType())) {
            add(event.getPlayer(), "trees_planted", 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTame(EntityTameEvent event) {
        if (event.getOwner() instanceof Player player) {
            add(player, "tamed/" + event.getEntity().getType().getKey().getKey(), 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCure(EntityTransformEvent event) {
        if (event.getTransformReason() == EntityTransformEvent.TransformReason.CURED
                && event.getEntity() instanceof ZombieVillager zombie) {
            OfflinePlayer curer = zombie.getConversionPlayer();
            Player player = curer == null ? null : curer.getPlayer();
            if (player != null) {
                add(player, "villagers_cured", 1);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRaid(RaidFinishEvent event) {
        for (Player player : event.getWinners()) {
            add(player, "raids_won", 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLoot(LootGenerateEvent event) {
        if (event.getEntity() instanceof Player player && event.getInventoryHolder() != null) {
            add(player, "loot_chests", 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExp(PlayerExpChangeEvent event) {
        add(event.getPlayer(), "xp_collected", event.getAmount());
    }

    static String lower(String text) {
        return text.toLowerCase(Locale.ROOT);
    }

    static boolean isEmpty(ItemStack item) {
        return item == null || item.isEmpty();
    }
}
