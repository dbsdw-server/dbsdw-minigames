package be.dbsdw.minigames.claims;

import be.dbsdw.minigames.claims.RaidRules.Placed;
import java.nio.ByteBuffer;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.TileState;
import org.bukkit.entity.Entity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * Remembers who placed what, in the world itself, so it survives restarts and needs no database:
 * <ul>
 *   <li>every placement of the last 15 minutes in the chunk's data ({@code dbsdwclaims:placed}), for the anti-trap
 *       rule (fresh blocks of others stay breakable for claimed players);</li>
 *   <li>the placer of every block entity (chests, barrels, beds, furnaces, ...) in that block's own data
 *       ({@code dbsdwclaims:placer}), forever, so a container is never mistaken for a natural one.</li>
 * </ul>
 * Older plain blocks come from CoreProtect through the decider ({@link ForeignBlocks}).
 */
public final class PlacementTracker implements Listener {
    private static final int ENTRY = 8 + 16 + 8;

    private final Plugin plugin;
    private final NamespacedKey freshKey;
    private final NamespacedKey placerKey;
    private final NamespacedKey machinesKey;
    private final long freshMillis;

    public PlacementTracker(Plugin plugin, long freshMillis) {
        this.plugin = plugin;
        this.freshKey = new NamespacedKey(plugin, "placed");
        this.placerKey = new NamespacedKey(plugin, "placer");
        this.machinesKey = new NamespacedKey(plugin, "machines");
        this.freshMillis = freshMillis;
    }

    // ------------------------------------------------------------------ pure helpers

    /** A block position as one long; identical to {@code coreprotect.pack} in the decider. */
    public static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    public static int[] unpack(long p) {
        return new int[] {(int) (p >> 38), (int) ((p << 52) >> 52), (int) ((p << 26) >> 38)};
    }

    static byte[] encode(Map<Long, Placed> entries) {
        ByteBuffer b = ByteBuffer.allocate(entries.size() * ENTRY);
        entries.forEach((pos, p) -> {
            b.putLong(pos);
            b.putLong(p.placer().getMostSignificantBits());
            b.putLong(p.placer().getLeastSignificantBits());
            b.putLong(p.placedAt());
        });
        return b.array();
    }

    static Map<Long, Placed> decode(byte[] data) {
        Map<Long, Placed> out = new LinkedHashMap<>();
        if (data == null || data.length % ENTRY != 0) {
            return out;
        }
        ByteBuffer b = ByteBuffer.wrap(data);
        while (b.remaining() >= ENTRY) {
            long pos = b.getLong();
            UUID u = new UUID(b.getLong(), b.getLong());
            out.put(pos, new Placed(u, b.getLong()));
        }
        return out;
    }

    static void prune(Map<Long, Placed> entries, long freshMillis, long now) {
        Iterator<Placed> it = entries.values().iterator();
        while (it.hasNext()) {
            if (now - it.next().placedAt() >= freshMillis) {
                it.remove();
            }
        }
    }

    // ------------------------------------------------------------------ world data (region thread of the block)

    /** The fresh placement of this block (last 15 minutes), or null. */
    public Placed fresh(Block block, long now) {
        byte[] data = block.getChunk().getPersistentDataContainer().get(freshKey, PersistentDataType.BYTE_ARRAY);
        if (data == null) {
            return null;
        }
        Placed p = decode(data).get(pack(block.getX(), block.getY(), block.getZ()));
        return p == null || now - p.placedAt() >= freshMillis ? null : p;
    }

    /** Every fresh placement (last 15 minutes) in a chunk, by packed position. On the chunk's region thread. */
    public Map<Long, Placed> freshIn(org.bukkit.Chunk chunk, long now) {
        Map<Long, Placed> m = decode(chunk.getPersistentDataContainer().get(freshKey, PersistentDataType.BYTE_ARRAY));
        prune(m, freshMillis, now);
        return m;
    }

    /** The recorded placer of a block entity (container, bed, ...), or null. */
    public Placed tilePlacer(Block block) {
        BlockState state = block.getState(false);
        if (!(state instanceof TileState tile)) {
            return null;
        }
        String v = tile.getPersistentDataContainer().get(placerKey, PersistentDataType.STRING);
        if (v == null) {
            return null;
        }
        int semi = v.indexOf(';');
        try {
            return new Placed(UUID.fromString(v.substring(0, semi)), Long.parseLong(v.substring(semi + 1)));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Pistons are no block entities: their placer is kept in the chunk's data for as long as they stand. */
    static boolean machine(Material m) {
        return m == Material.PISTON || m == Material.STICKY_PISTON;
    }

    /** Who placed this piston, or null. */
    public Placed machinePlacer(Block block) {
        byte[] data = block.getChunk().getPersistentDataContainer().get(machinesKey, PersistentDataType.BYTE_ARRAY);
        return data == null ? null : decode(data).get(pack(block.getX(), block.getY(), block.getZ()));
    }

    /** Who placed an armor stand, item frame, painting, boat, minecart or end crystal, or null. */
    public Placed entityPlacer(Entity entity) {
        String v = entity.getPersistentDataContainer().get(placerKey, PersistentDataType.STRING);
        if (v == null) {
            return null;
        }
        int semi = v.indexOf(';');
        try {
            return new Placed(UUID.fromString(v.substring(0, semi)), Long.parseLong(v.substring(semi + 1)));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void editMachines(Block block, UUID placer, long now) {
        PersistentDataContainer pdc = block.getChunk().getPersistentDataContainer();
        Map<Long, Placed> m = decode(pdc.get(machinesKey, PersistentDataType.BYTE_ARRAY));
        long pos = pack(block.getX(), block.getY(), block.getZ());
        if (placer == null) {
            if (m.remove(pos) == null) {
                return;
            }
        } else {
            m.put(pos, new Placed(placer, now));
        }
        if (m.isEmpty()) {
            pdc.remove(machinesKey);
        } else {
            pdc.set(machinesKey, PersistentDataType.BYTE_ARRAY, encode(m));
        }
    }

    private void record(Block block, UUID placer, long now) {
        if (machine(block.getType())) {
            editMachines(block, placer, now);
        }
        PersistentDataContainer pdc = block.getChunk().getPersistentDataContainer();
        Map<Long, Placed> m = decode(pdc.get(freshKey, PersistentDataType.BYTE_ARRAY));
        prune(m, freshMillis, now);
        m.put(pack(block.getX(), block.getY(), block.getZ()), new Placed(placer, now));
        pdc.set(freshKey, PersistentDataType.BYTE_ARRAY, encode(m));
        // the block entity exists only after the event: write its placer one tick later, on the same region
        plugin.getServer().getRegionScheduler().runDelayed(plugin, block.getLocation(), t -> {
            BlockState state = block.getState(false);
            if (state instanceof TileState tile) {
                tile.getPersistentDataContainer().set(placerKey, PersistentDataType.STRING, placer + ";" + now);
            }
        }, 1L);
    }

    private void forget(Block block) {
        if (machine(block.getType())) {
            editMachines(block, null, 0);
        }
        PersistentDataContainer pdc = block.getChunk().getPersistentDataContainer();
        byte[] data = pdc.get(freshKey, PersistentDataType.BYTE_ARRAY);
        if (data == null) {
            return;
        }
        Map<Long, Placed> m = decode(data);
        if (m.remove(pack(block.getX(), block.getY(), block.getZ())) != null) {
            prune(m, freshMillis, System.currentTimeMillis());
            if (m.isEmpty()) {
                pdc.remove(freshKey);
            } else {
                pdc.set(freshKey, PersistentDataType.BYTE_ARRAY, encode(m));
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        long now = System.currentTimeMillis();
        UUID who = event.getPlayer().getUniqueId();
        if (event instanceof BlockMultiPlaceEvent multi) {
            for (BlockState s : multi.getReplacedBlockStates()) {
                record(s.getBlock(), who, now);
            }
        } else {
            record(event.getBlockPlaced(), who, now);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent event) {
        if (event.getPlayer() != null) {
            event.getEntity().getPersistentDataContainer().set(placerKey, PersistentDataType.STRING,
                    event.getPlayer().getUniqueId() + ";" + System.currentTimeMillis());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent event) {
        if (event.getPlayer() != null) {
            event.getEntity().getPersistentDataContainer().set(placerKey, PersistentDataType.STRING,
                    event.getPlayer().getUniqueId() + ";" + System.currentTimeMillis());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        forget(event.getBlock());
    }
}
