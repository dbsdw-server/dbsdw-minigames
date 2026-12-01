package be.dbsdw.minigames.museum;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;

/** Every exhibit of the room (exhibits.yml, generated with the room), with lookups by id, by block and by stand. */
final class ExhibitBook {
    private final Map<String, Exhibit> byId = new LinkedHashMap<>();
    private final Map<Integer, Exhibit> byBlock = new HashMap<>();
    private final Map<String, List<Exhibit>> byStand = new LinkedHashMap<>();
    private final List<String> problems = new ArrayList<>();

    static int key(int x, int y, int z) {
        return (x & 0x3FF) << 20 | (y & 0x3FF) << 10 | (z & 0x3FF);
    }

    static ExhibitBook load(ConfigurationSection root) {
        ExhibitBook book = new ExhibitBook();
        ConfigurationSection all = root.getConfigurationSection("exhibits");
        if (all == null) {
            book.problems.add("no exhibits section");
            return book;
        }
        // Exhibit ids contain dots, which YAML paths split on: walk the nested sections down to the leaves.
        book.walk(all, "");
        return book;
    }

    private void walk(ConfigurationSection section, String prefix) {
        for (String key : section.getKeys(false)) {
            ConfigurationSection child = section.getConfigurationSection(key);
            if (child == null) {
                continue;
            }
            String id = prefix.isEmpty() ? key : prefix + "." + key;
            if (child.contains("kind")) {
                add(id, child);
            } else {
                walk(child, id);
            }
        }
    }

    private void add(String id, ConfigurationSection s) {
        Exhibit.Kind kind;
        try {
            kind = Exhibit.Kind.valueOf(s.getString("kind", "").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            problems.add(id + ": unknown kind " + s.getString("kind"));
            return;
        }
        int[] pos = ints(s.getIntegerList("pos"));
        if (pos.length != 3) {
            problems.add(id + ": pos needs 3 numbers");
            return;
        }
        List<int[]> hits = new ArrayList<>();
        for (Object hit : s.getList("hits", List.of())) {
            if (hit instanceof List<?> list) {
                hits.add(list.stream().mapToInt(o -> ((Number) o).intValue()).toArray());
            }
        }
        int[] sign = s.contains("sign") ? ints(s.getIntegerList("sign")) : null;
        Exhibit e = new Exhibit(id, kind, pos, s.getString("facing"), s.getString("accepts", ""), s.getInt("points"),
                s.getString("wing", ""), List.copyOf(hits), sign, s.getString("sign-facing"), s.getString("slot"),
                s.getString("stand"), s.getString("label"), (float) s.getDouble("yaw"));
        byId.put(id, e);
        if (kind != Exhibit.Kind.STAND) {
            byBlock.put(key(pos[0], pos[1], pos[2]), e);
        }
        for (int[] hit : hits) {
            // A stand's platform is shared by its six slots: clicks on it go to the stand, not one slot.
            if (kind != Exhibit.Kind.STAND) {
                byBlock.put(key(hit[0], hit[1], hit[2]), e);
            }
        }
        if (e.stand() != null) {
            byStand.computeIfAbsent(e.stand(), k -> new ArrayList<>()).add(e);
        }
    }

    private static int[] ints(List<Integer> list) {
        return list.stream().mapToInt(Integer::intValue).toArray();
    }

    Exhibit get(String id) {
        return byId.get(id);
    }

    List<Exhibit> all() {
        return List.copyOf(byId.values());
    }

    /** The exhibit shown at or clicked through this room block, or null. */
    Exhibit atBlock(int x, int y, int z) {
        return byBlock.get(key(x, y, z));
    }

    /** The slots of one armour stand, in head-to-offhand order. */
    List<Exhibit> stand(String stand) {
        return byStand.getOrDefault(stand, List.of());
    }

    Map<String, List<Exhibit>> stands() {
        return Collections.unmodifiableMap(byStand);
    }

    /** The stand whose platform is at this room block, or null. */
    String standAt(int x, int y, int z) {
        for (Map.Entry<String, List<Exhibit>> entry : byStand.entrySet()) {
            int[] p = entry.getValue().getFirst().pos();
            if (p[0] == x && p[1] == y && p[2] == z) {
                return entry.getKey();
            }
        }
        return null;
    }

    int totalPoints() {
        return byId.values().stream().mapToInt(Exhibit::points).sum();
    }

    List<String> problems() {
        return List.copyOf(problems);
    }
}
