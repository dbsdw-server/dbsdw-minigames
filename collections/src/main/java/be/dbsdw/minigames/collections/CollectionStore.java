package be.dbsdw.minigames.collections;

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

/** One YAML file per player in {@code players/}; loaded on pre-login, written by {@link #flush()} when changed. */
final class CollectionStore implements Listener {
    private final File dir;
    private final Logger log;
    private final Map<UUID, CollectionProgress> cache = new ConcurrentHashMap<>();

    CollectionStore(File dataFolder, Logger log) {
        this.dir = new File(dataFolder, "players");
        this.log = log;
        if (!dir.isDirectory() && !dir.mkdirs()) {
            log.warning("cannot create " + dir);
        }
    }

    CollectionProgress get(UUID id) {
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

    private static Map<String, Integer> ints(ConfigurationSection section) {
        Map<String, Integer> map = new HashMap<>();
        if (section != null) {
            for (String key : section.getKeys(false)) {
                map.put(key, section.getInt(key));
            }
        }
        return map;
    }

    private CollectionProgress load(UUID id) {
        CollectionProgress progress = new CollectionProgress();
        File file = file(id);
        if (file.isFile()) {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            progress.load(new CollectionProgress.Data(new HashSet<>(yaml.getStringList("discovered")),
                    ints(yaml.getConfigurationSection("claimed")), ints(yaml.getConfigurationSection("announced")),
                    new HashSet<>(yaml.getStringList("categories"))));
        }
        return progress;
    }

    synchronized void flush() {
        for (Map.Entry<UUID, CollectionProgress> entry : cache.entrySet()) {
            CollectionProgress.Data data = entry.getValue().takeIfDirty();
            if (data != null) {
                write(entry.getKey(), data);
            } else if (Bukkit.getPlayer(entry.getKey()) == null) {
                cache.remove(entry.getKey(), entry.getValue());
            }
        }
    }

    private void write(UUID id, CollectionProgress.Data data) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("discovered", data.discovered().stream().sorted().toList());
        data.claimed().forEach((key, value) -> yaml.set("claimed." + key, value));
        data.announced().forEach((key, value) -> yaml.set("announced." + key, value));
        yaml.set("categories", data.categories().stream().sorted().toList());
        File temp = new File(dir, id + ".yml.tmp");
        try {
            yaml.save(temp);
            Files.move(temp.toPath(), file(id).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            log.log(Level.WARNING, "cannot save collection progress of " + id, e);
        }
    }
}
