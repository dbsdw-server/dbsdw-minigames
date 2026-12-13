package be.dbsdw.minigames.claims;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * WorldGuard's regions (spawn, museum, shops, event areas), read from its own files so DbsdwClaims needs no WorldGuard
 * API: no claims in or next to them, and {@code /claim escape} never puts anyone inside one that denies entry.
 * Polygons count as their bounding box.
 */
public final class Regions {
    public record Region(String world, String id, int minX, int minZ, int maxX, int maxZ, boolean entryDeny) {}

    private final List<Region> regions;

    private Regions(List<Region> regions) {
        this.regions = List.copyOf(regions);
    }

    public static Regions empty() {
        return new Regions(List.of());
    }

    /** Reads {@code <worldGuard>/worlds/<world>/regions.yml} for each world. Broken or missing files count as empty. */
    public static Regions load(Path worldGuard, Set<String> worlds) {
        List<Region> out = new ArrayList<>();
        for (String world : worlds) {
            Path f = worldGuard.resolve("worlds").resolve(world).resolve("regions.yml");
            if (!Files.isRegularFile(f)) {
                continue;
            }
            YamlConfiguration y = YamlConfiguration.loadConfiguration(f.toFile());
            ConfigurationSection rs = y.getConfigurationSection("regions");
            if (rs == null) {
                continue;
            }
            for (String id : rs.getKeys(false)) {
                ConfigurationSection r = rs.getConfigurationSection(id);
                if (r == null) {
                    continue;
                }
                String type = r.getString("type", "");
                boolean deny = "deny".equalsIgnoreCase(r.getString("flags.entry", ""));
                if (type.equals("cuboid")) {
                    int x1 = (int) Math.floor(r.getDouble("min.x"));
                    int z1 = (int) Math.floor(r.getDouble("min.z"));
                    int x2 = (int) Math.floor(r.getDouble("max.x"));
                    int z2 = (int) Math.floor(r.getDouble("max.z"));
                    out.add(new Region(world, id, Math.min(x1, x2), Math.min(z1, z2), Math.max(x1, x2), Math.max(z1, z2), deny));
                } else if (type.equals("poly2d")) {
                    int minX = Integer.MAX_VALUE;
                    int minZ = Integer.MAX_VALUE;
                    int maxX = Integer.MIN_VALUE;
                    int maxZ = Integer.MIN_VALUE;
                    for (Map<?, ?> p : r.getMapList("points")) {
                        int x = (int) Math.floor(((Number) p.get("x")).doubleValue());
                        int z = (int) Math.floor(((Number) p.get("z")).doubleValue());
                        minX = Math.min(minX, x);
                        minZ = Math.min(minZ, z);
                        maxX = Math.max(maxX, x);
                        maxZ = Math.max(maxZ, z);
                    }
                    if (minX <= maxX) {
                        out.add(new Region(world, id, minX, minZ, maxX, maxZ, deny));
                    }
                }
            }
        }
        return new Regions(out);
    }

    public List<Region> all() {
        return regions;
    }

    /** Whether a chunk lies in a region or within {@code margin} chunks of one. */
    public boolean near(ChunkKey chunk, int margin) {
        for (Region r : regions) {
            if (r.world().equals(chunk.world()) && chunk.x() >= (r.minX() >> 4) - margin && chunk.x() <= (r.maxX() >> 4) + margin
                    && chunk.z() >= (r.minZ() >> 4) - margin && chunk.z() <= (r.maxZ() >> 4) + margin) {
                return true;
            }
        }
        return false;
    }

    public boolean entryDenied(String world, int x, int z) {
        for (Region r : regions) {
            if (r.entryDeny() && r.world().equals(world) && x >= r.minX() && x <= r.maxX() && z >= r.minZ() && z <= r.maxZ()) {
                return true;
            }
        }
        return false;
    }
}
