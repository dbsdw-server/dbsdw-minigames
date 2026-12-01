package be.dbsdw.minigames.museum;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * index.yml: which room number belongs to whom, the owners' names (to visit them by name while they are offline)
 * and their scores (for the browser). Room numbers are handed out in order and never reused.
 */
final class RoomIndex {
    /** One museum in the browser. */
    record Entry(UUID owner, String name, int room, int score, int filled) {}

    private final File file;
    private final Logger log;
    private int next;
    private final Map<UUID, Entry> entries = new LinkedHashMap<>();
    private final Map<Integer, UUID> byRoom = new HashMap<>();
    private final Map<String, UUID> byName = new HashMap<>();

    RoomIndex(File dataFolder, Logger log) {
        this.file = new File(dataFolder, "index.yml");
        this.log = log;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        next = yaml.getInt("next", 0);
        for (Map<?, ?> map : yaml.getMapList("rooms")) {
            try {
                UUID owner = UUID.fromString(String.valueOf(map.get("owner")));
                Entry e = new Entry(owner, String.valueOf(map.get("name")), ((Number) map.get("room")).intValue(),
                        map.get("score") instanceof Number n ? n.intValue() : 0,
                        map.get("filled") instanceof Number n ? n.intValue() : 0);
                put(e);
                next = Math.max(next, e.room() + 1);
            } catch (RuntimeException ex) {
                log.warning("index.yml: skipped a broken entry " + map);
            }
        }
    }

    private void put(Entry e) {
        entries.put(e.owner(), e);
        if (e.room() >= 0) {
            byRoom.put(e.room(), e.owner());
        }
        byName.put(e.name().toLowerCase(Locale.ROOT), e.owner());
    }

    /** The owner's room number, handing out the next free one the first time. */
    synchronized int assign(UUID owner, String name) {
        Entry e = entries.get(owner);
        if (e != null && e.room() >= 0) {
            return e.room();
        }
        int room = next++;
        put(new Entry(owner, name, room, e == null ? 0 : e.score(), e == null ? 0 : e.filled()));
        save();
        return room;
    }

    /** The room number of this player, or -1 when they never opened their museum. */
    synchronized int roomOf(UUID owner) {
        Entry e = entries.get(owner);
        return e == null ? -1 : e.room();
    }

    synchronized UUID ownerOf(int room) {
        return byRoom.get(room);
    }

    synchronized UUID byName(String name) {
        return byName.get(name.toLowerCase(Locale.ROOT));
    }

    synchronized String name(UUID owner) {
        Entry e = entries.get(owner);
        return e == null ? null : e.name();
    }

    /** Keeps the owner's current name (players can rename). */
    synchronized void seen(UUID owner, String name) {
        Entry e = entries.get(owner);
        if (e != null && !e.name().equals(name)) {
            byName.remove(e.name().toLowerCase(Locale.ROOT));
            put(new Entry(owner, name, e.room(), e.score(), e.filled()));
            save();
        }
    }

    synchronized void score(UUID owner, int score, int filled) {
        Entry e = entries.get(owner);
        if (e != null && (e.score() != score || e.filled() != filled)) {
            put(new Entry(owner, e.name(), e.room(), score, filled));
            save();
        }
    }

    /** Every museum, highest score first. */
    synchronized List<Entry> ranked() {
        List<Entry> list = new ArrayList<>(entries.values());
        list.sort(Comparator.comparingInt(Entry::score).reversed().thenComparing(Entry::name, String.CASE_INSENSITIVE_ORDER));
        return list;
    }

    synchronized List<String> names() {
        return entries.values().stream().map(Entry::name).toList();
    }

    private void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("next", next);
        List<Map<String, Object>> rooms = new ArrayList<>();
        for (Entry e : entries.values()) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("owner", e.owner().toString());
            map.put("name", e.name());
            map.put("room", e.room());
            map.put("score", e.score());
            map.put("filled", e.filled());
            rooms.add(map);
        }
        yaml.set("rooms", rooms);
        File temp = new File(file.getParentFile(), "index.yml.tmp");
        try {
            yaml.save(temp);
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            log.warning("cannot save index.yml: " + e.getMessage());
        }
    }
}
