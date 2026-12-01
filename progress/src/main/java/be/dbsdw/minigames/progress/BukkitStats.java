package be.dbsdw.minigames.progress;

import java.util.Iterator;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Statistic;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.advancement.Advancement;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;

/** Reads a live player's statistics and advancements; use on the player's thread. */
final class BukkitStats implements StatSource {
    private final Player player;
    private final Counters counters;
    private int advancements = -1;

    BukkitStats(Player player, Counters counters) {
        this.player = player;
        this.counters = counters;
    }

    @Override
    public long counter(String key) {
        return counters.get(player, key);
    }

    @Override
    public int level() {
        return player.getLevel();
    }

    @Override
    public int wearing(java.util.List<String> materials, String enchantment, int minLevel) {
        Enchantment wanted = enchantment == null ? null : enchantmentOf(enchantment);
        int pieces = 0;
        for (ItemStack item : player.getInventory().getArmorContents()) {
            if (item != null && materials.contains(item.getType().name())
                    && (wanted == null || item.getEnchantmentLevel(wanted) >= minLevel)) {
                pieces++;
            }
        }
        return pieces;
    }

    @Override
    public int enchantment(String enchantment) {
        Enchantment wanted = enchantmentOf(enchantment);
        if (wanted == null) {
            return 0;
        }
        int best = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            if (item == null || item.isEmpty()) {
                continue;
            }
            best = Math.max(best, item.getEnchantmentLevel(wanted));
            if (item.getItemMeta() instanceof EnchantmentStorageMeta book) {
                best = Math.max(best, book.getStoredEnchantLevel(wanted));
            }
        }
        return best;
    }

    static Enchantment enchantmentOf(String name) {
        NamespacedKey key = NamespacedKey.fromString(name.toLowerCase(Locale.ROOT));
        return key == null ? null : RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(key);
    }

    @Override
    public long statistic(String stat, String subject) {
        Statistic statistic = Statistic.valueOf(stat);
        return switch (statistic.getType()) {
            case UNTYPED -> player.getStatistic(statistic);
            case BLOCK, ITEM -> player.getStatistic(statistic, Material.valueOf(subject));
            case ENTITY -> player.getStatistic(statistic, EntityType.valueOf(subject));
        };
    }

    @Override
    public boolean advancement(String key) {
        NamespacedKey parsed = NamespacedKey.fromString(key);
        Advancement advancement = parsed == null ? null : Bukkit.getAdvancement(parsed);
        return advancement != null && player.getAdvancementProgress(advancement).isDone();
    }

    /** Counted once per reader: advancements with a display (recipe unlocks have none). */
    @Override
    public int advancementsDone() {
        if (advancements < 0) {
            int done = 0;
            for (Iterator<Advancement> it = Bukkit.advancementIterator(); it.hasNext(); ) {
                Advancement advancement = it.next();
                if (advancement.getDisplay() != null && player.getAdvancementProgress(advancement).isDone()) {
                    done++;
                }
            }
            advancements = done;
        }
        return advancements;
    }

    /** Why a statistic goal cannot be read ({@code stat} with an optional subject), or null when it can. */
    static String problem(String stat, String subject) {
        Statistic statistic;
        try {
            statistic = Statistic.valueOf(stat.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return "unknown statistic " + stat;
        }
        try {
            switch (statistic.getType()) {
                case UNTYPED -> {
                    if (subject != null) {
                        return stat + " takes no material or entity";
                    }
                }
                case BLOCK -> {
                    if (subject == null || !Material.valueOf(subject).isBlock()) {
                        return stat + " needs a block, got " + subject;
                    }
                }
                case ITEM -> {
                    if (subject == null || !Material.valueOf(subject).isItem()) {
                        return stat + " needs an item, got " + subject;
                    }
                }
                case ENTITY -> {
                    if (subject == null) {
                        return stat + " needs an entity type";
                    }
                    EntityType.valueOf(subject);
                }
            }
        } catch (IllegalArgumentException e) {
            return "unknown material or entity " + subject;
        }
        return null;
    }
}
