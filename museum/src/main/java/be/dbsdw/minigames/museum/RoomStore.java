package be.dbsdw.minigames.museum;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * One YAML file per player in {@code rooms/}. Unlike the other survival stores this one writes at once on every
 * change ({@link #save}): a donated item must be on disk before the player walks away without it.
 */
final class RoomStore {
    private final File dir;
    private final Logger log;
    private final Map<UUID, RoomData> cache = new ConcurrentHashMap<>();

    RoomStore(File dataFolder, Logger log) {
        this.dir = new File(dataFolder, "rooms");
        this.log = log;
        if (!dir.isDirectory() && !dir.mkdirs()) {
            log.warning("cannot create " + dir);
        }
    }

    RoomData get(UUID id) {
        return cache.computeIfAbsent(id, this::load);
    }

    private File file(UUID id) {
        return new File(dir, id + ".yml");
    }

    private RoomData load(UUID id) {
        RoomData data = new RoomData();
        File file = file(id);
        if (!file.isFile()) {
            return data;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        data.room(yaml.getInt("room", -1));
        data.builtVersion(yaml.getInt("built", 0));
        if (yaml.isConfigurationSection("return")) {
            data.back(new RoomData.Return(yaml.getString("return.world", ""), yaml.getDouble("return.x"), yaml.getDouble("return.y"),
                    yaml.getDouble("return.z"), (float) yaml.getDouble("return.yaw"), (float) yaml.getDouble("return.pitch")));
        }
        for (Map<?, ?> entry : yaml.getMapList("exhibits")) {
            Object exhibit = entry.get("id");
            Object item = entry.get("item");
            Object time = entry.get("time");
            if (exhibit == null || item == null) {
                log.warning("rooms/" + id + ".yml: an exhibit without id or item");
                continue;
            }
            data.donate(exhibit.toString(), Base64.getDecoder().decode(item.toString()),
                    time instanceof Number n ? n.longValue() : 0L);
        }
        return data;
    }

    /** Writes the player's file now (temp file, then an atomic move). Throws when the disk refuses. */
    void save(UUID id) throws IOException {
        RoomData data = get(id);
        YamlConfiguration yaml = new YamlConfiguration();
        synchronized (data) {
            yaml.set("room", data.room());
            yaml.set("built", data.builtVersion());
            RoomData.Return back = data.back();
            if (back != null) {
                yaml.set("return.world", back.world());
                yaml.set("return.x", back.x());
                yaml.set("return.y", back.y());
                yaml.set("return.z", back.z());
                yaml.set("return.yaw", back.yaw());
                yaml.set("return.pitch", back.pitch());
            }
            List<Map<String, Object>> list = new ArrayList<>();
            data.snapshot().forEach((exhibit, stored) -> {
                Map<String, Object> map = new LinkedHashMap<>();
                map.put("id", exhibit);
                map.put("item", Base64.getEncoder().encodeToString(stored.item()));
                map.put("time", stored.time());
                list.add(map);
            });
            yaml.set("exhibits", list);
        }
        File temp = new File(dir, id + ".yml.tmp");
        yaml.save(temp);
        Files.move(temp.toPath(), file(id).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** {@link #save} for changes that are not about items (room number, return point): a failure is only logged. */
    void saveQuietly(UUID id) {
        try {
            save(id);
        } catch (IOException e) {
            log.warning("cannot save museum data of " + id + ": " + e.getMessage());
        }
    }

    /** Drops players who are offline from memory; their files are always up to date. */
    void forget(UUID id) {
        cache.remove(id);
    }
}
