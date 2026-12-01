package be.dbsdw.minigames.quests;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

/**
 * One YAML file per player in {@code players/}. Loaded on the async pre-login, kept in memory, written by
 * {@link #flush()} (async, every minute and on disable) only when something changed. Offline players are dropped from
 * memory once their file is up to date.
 */
final class PlayerStore implements Listener {
    private final File dir;
    private final Logger log;
    private final Map<UUID, PlayerProgress> cache = new ConcurrentHashMap<>();

    PlayerStore(File dataFolder, Logger log) {
        this.dir = new File(dataFolder, "players");
        this.log = log;
        if (!dir.isDirectory() && !dir.mkdirs()) {
            log.warning("cannot create " + dir);
        }
    }

    PlayerProgress get(UUID id) {
        return cache.computeIfAbsent(id, this::load);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() == AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            get(event.getUniqueId());
        }
    }

    private File file(UUID id) {
        return new File(dir, id + ".yml");
    }

    private PlayerProgress load(UUID id) {
        PlayerProgress progress = new PlayerProgress();
        File file = file(id);
        if (!file.isFile()) {
            return progress;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        Map<String, Long> delivered = new HashMap<>();
        ConfigurationSection quests = yaml.getConfigurationSection("delivered");
        if (quests != null) {
            for (String quest : quests.getKeys(false)) {
                ConfigurationSection goals = quests.getConfigurationSection(quest);
                if (goals != null) {
                    for (String goal : goals.getKeys(false)) {
                        delivered.put(quest + "." + goal, goals.getLong(goal));
                    }
                }
            }
        }
        Map<String, Long> baselines = new HashMap<>();
        ConfigurationSection base = yaml.getConfigurationSection("baselines");
        if (base != null) {
            for (String quest : base.getKeys(false)) {
                ConfigurationSection goals = base.getConfigurationSection(quest);
                if (goals != null) {
                    for (String goal : goals.getKeys(false)) {
                        baselines.put(quest + "." + goal, goals.getLong(goal));
                    }
                }
            }
        }
        Map<Quest.Pool, PlayerProgress.Assigned> assigned = new java.util.EnumMap<>(Quest.Pool.class);
        for (Quest.Pool pool : Quest.Pool.values()) {
            ConfigurationSection a = yaml.getConfigurationSection("assigned." + pool.name().toLowerCase());
            if (a != null) {
                assigned.put(pool, new PlayerProgress.Assigned(a.getString("period", ""), a.getStringList("quests")));
            }
        }
        progress.load(new PlayerProgress.Data(delivered, new HashSet<>(yaml.getStringList("claimed")),
                new HashSet<>(yaml.getStringList("announced")), yaml.getString("pinned"), baselines, assigned,
                yaml.getInt("streak"), yaml.getString("streak-day")));
        return progress;
    }

    /** Writes every changed player; forgets offline players whose file is current. */
    synchronized void flush() {
        for (Map.Entry<UUID, PlayerProgress> entry : cache.entrySet()) {
            PlayerProgress.Data data = entry.getValue().takeIfDirty();
            if (data != null) {
                write(entry.getKey(), data);
            } else if (Bukkit.getPlayer(entry.getKey()) == null) {
                cache.remove(entry.getKey(), entry.getValue());
            }
        }
    }

    private void write(UUID id, PlayerProgress.Data data) {
        YamlConfiguration yaml = new YamlConfiguration();
        data.delivered().forEach((key, value) -> yaml.set("delivered." + key, value));
        yaml.set("claimed", data.claimed().stream().sorted().toList());
        yaml.set("announced", data.announced().stream().sorted().toList());
        yaml.set("pinned", data.pinned());
        data.baselines().forEach((key, value) -> yaml.set("baselines." + key, value));
        data.assigned().forEach((pool, a) -> {
            yaml.set("assigned." + pool.name().toLowerCase() + ".period", a.period());
            yaml.set("assigned." + pool.name().toLowerCase() + ".quests", a.quests());
        });
        yaml.set("streak", data.streak());
        yaml.set("streak-day", data.streakDay());
        File target = file(id);
        File temp = new File(dir, id + ".yml.tmp");
        try {
            yaml.save(temp);
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            log.log(Level.WARNING, "cannot save quest progress of " + id, e);
        }
    }
}
