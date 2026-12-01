package be.dbsdw.minigames.progress;

import java.util.List;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * Our own counters for what vanilla statistics do not count, stored on the player (persistent data, saved with the
 * player file). Names: a plain counter ({@code brewed}) or a family with a subject ({@code smelted/iron_ingot},
 * {@code enchanted/sharpness}, {@code harvested/wheat}); a family also keeps its total under the plain name.
 */
public final class Counters {
    /** Plain counters and families (a family takes {@code <family>/<subject>}). */
    public static final List<String> PLAIN = List.of("brewed", "smelted", "enchanted", "enchant_levels", "harvested",
            "villagers_cured", "raids_won", "tamed", "trees_planted", "loot_chests", "xp_collected", "days_played",
            "items_repaired");
    public static final List<String> FAMILIES = List.of("smelted", "enchanted", "harvested", "tamed");

    private final Plugin plugin;
    private final NamespacedKey container;

    Counters(Plugin plugin) {
        this.plugin = plugin;
        this.container = new NamespacedKey(plugin, "counters");
    }

    /** Why a counter name cannot be counted, or null. */
    public static String problem(String name) {
        String key = name == null ? "" : name.toLowerCase(Locale.ROOT);
        int slash = key.indexOf('/');
        if (slash < 0) {
            return PLAIN.contains(key) ? null : "unknown counter " + name + " (known: " + PLAIN + ")";
        }
        String family = key.substring(0, slash);
        if (!FAMILIES.contains(family)) {
            return "unknown counter family " + family + " (known: " + FAMILIES + ")";
        }
        return key.substring(slash + 1).matches("[a-z0-9_.\\-]+") ? null : "bad counter subject in " + name;
    }

    private NamespacedKey key(String name) {
        return new NamespacedKey(plugin, name.toLowerCase(Locale.ROOT));
    }

    /** Reads a counter; call on the player's thread. */
    long get(Player player, String name) {
        PersistentDataContainer counters = player.getPersistentDataContainer().get(container, PersistentDataType.TAG_CONTAINER);
        if (counters == null) {
            return 0;
        }
        Long value = counters.get(key(name), PersistentDataType.LONG);
        return value == null ? 0 : value;
    }

    /**
     * Adds to a counter (and, for {@code family/subject}, to the family total) on the player's thread; safe to call
     * from any thread.
     */
    void add(Player player, String name, long amount, Runnable then) {
        if (amount <= 0) {
            return;
        }
        Runnable work = () -> {
            PersistentDataContainer root = player.getPersistentDataContainer();
            PersistentDataContainer counters = root.get(container, PersistentDataType.TAG_CONTAINER);
            if (counters == null) {
                counters = root.getAdapterContext().newPersistentDataContainer();
            }
            increment(counters, name, amount);
            int slash = name.indexOf('/');
            if (slash > 0) {
                increment(counters, name.substring(0, slash), amount);
            }
            root.set(container, PersistentDataType.TAG_CONTAINER, counters);
            then.run();
        };
        if (Bukkit.isOwnedByCurrentRegion(player)) {
            work.run();
        } else {
            player.getScheduler().execute(plugin, work, null, 1);
        }
    }

    private void increment(PersistentDataContainer counters, String name, long amount) {
        NamespacedKey key = key(name);
        Long value = counters.get(key, PersistentDataType.LONG);
        counters.set(key, PersistentDataType.LONG, (value == null ? 0 : value) + amount);
    }
}
