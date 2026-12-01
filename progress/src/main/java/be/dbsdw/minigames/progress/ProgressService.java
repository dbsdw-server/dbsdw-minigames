package be.dbsdw.minigames.progress;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * The progress tracker the survival plugins build on: live statistics, the player's rank, a "something changed" signal
 * on the player's own thread, one tracked boss bar per player and buttons on the profile menu.
 *
 * <p>Get it with {@link #get()} from a plugin that depends on DbsdwProgress.
 */
public final class ProgressService {
    private final Plugin plugin;
    private final RankRules rules;
    private final List<Consumer<Player>> listeners = new CopyOnWriteArrayList<>();
    private final List<ProfileSection> sections = new CopyOnWriteArrayList<>();
    private final Set<UUID> pending = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Tracked> tracked = new ConcurrentHashMap<>();
    private final long delayTicks;
    private Counters counters;

    private record Tracked(String owner, BossBar bar) {}

    ProgressService(Plugin plugin, RankRules rules, long delayTicks) {
        this.plugin = plugin;
        this.rules = rules;
        this.delayTicks = Math.max(1, delayTicks);
    }

    public static ProgressService get() {
        ProgressService service = Bukkit.getServicesManager().load(ProgressService.class);
        if (service == null) {
            throw new IllegalStateException("DbsdwProgress is not enabled");
        }
        return service;
    }

    /** The player's live statistics; use on the player's thread and only for the current tick. */
    public StatSource stats(Player player) {
        return new BukkitStats(player, counters);
    }

    void counters(Counters counters) {
        this.counters = counters;
    }

    /** Adds to one of our own counters ({@link Counters}) from any thread; quests and other plugins may count too. */
    public void addCounter(Player player, String name, long amount) {
        counters.add(player, name, amount, () -> requestCheck(player));
    }

    /** Why a counter name cannot be counted, or null. */
    public String counterProblem(String name) {
        return Counters.problem(name);
    }

    /** Why an enchantment name (e.g. {@code sharpness}, {@code minecraft:mending}) is unknown, or null. */
    public String enchantmentProblem(String name) {
        return BukkitStats.enchantmentOf(name) == null ? "unknown enchantment " + name : null;
    }

    public RankRules rules() {
        return rules;
    }

    public Rank rank(Player player) {
        return rules.rank(stats(player));
    }

    /** Why a statistic goal ({@code stat} plus optional material/entity) cannot be read, or null when it can. */
    public String statProblem(String stat, String subject) {
        return BukkitStats.problem(stat, subject);
    }

    /**
     * Calls {@code listener} on the player's thread whenever their statistics may have changed: shortly after a
     * statistic goes up (debounced), on join and on the regular check.
     */
    public void onCheck(Consumer<Player> listener) {
        listeners.add(listener);
    }

    /** Schedules a check for the player soon, once however often it is asked for. */
    public void requestCheck(Player player) {
        if (pending.add(player.getUniqueId())) {
            boolean scheduled = player.getScheduler().execute(plugin, () -> {
                pending.remove(player.getUniqueId());
                check(player);
            }, () -> pending.remove(player.getUniqueId()), delayTicks);
            if (!scheduled) {
                pending.remove(player.getUniqueId());
            }
        }
    }

    /** Runs the listeners now; call on the player's thread. */
    public void check(Player player) {
        if (!player.isOnline()) {
            return;
        }
        for (Consumer<Player> listener : listeners) {
            try {
                listener.accept(player);
            } catch (RuntimeException e) {
                plugin.getLogger().log(java.util.logging.Level.WARNING, "progress check failed for " + player.getName(), e);
            }
        }
    }

    /** Shows (or updates) the player's tracked boss bar; one per player, the last owner wins. */
    public void track(Player player, String owner, Component name, float progress, BossBar.Color color) {
        float clamped = Math.max(0, Math.min(1, progress));
        Tracked current = tracked.get(player.getUniqueId());
        if (current != null && current.owner().equals(owner)) {
            current.bar().name(name).progress(clamped).color(color);
            return;
        }
        if (current != null) {
            player.hideBossBar(current.bar());
        }
        BossBar bar = BossBar.bossBar(name, clamped, color, BossBar.Overlay.NOTCHED_10);
        tracked.put(player.getUniqueId(), new Tracked(owner, bar));
        player.showBossBar(bar);
    }

    /** Hides the tracked boss bar if {@code owner} shows it. */
    public void untrack(Player player, String owner) {
        Tracked current = tracked.get(player.getUniqueId());
        if (current != null && current.owner().equals(owner)) {
            tracked.remove(player.getUniqueId());
            player.hideBossBar(current.bar());
        }
    }

    public void actionBar(Player player, Component text) {
        player.sendActionBar(text);
    }

    public void addProfileSection(ProfileSection section) {
        sections.add(section);
    }

    List<ProfileSection> sections() {
        return List.copyOf(sections);
    }

    void forget(UUID id) {
        pending.remove(id);
        tracked.remove(id);
    }
}
