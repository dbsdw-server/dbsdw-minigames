package be.dbsdw.minigames.claims;

import be.dbsdw.minigames.claims.RaidRules.Placed;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Who placed a block, for the no-raid rules: the block entity's own record, the chunk's fresh placements, or the
 * decider's CoreProtect index (per chunk, cached 10 minutes). While the decider's answer is not there yet (or the
 * decider is down) the answer is "unknown": a claimed player's break is then refused with "checking", never allowed
 * blindly.
 */
public final class ForeignBlocks {
    static final long TTL_MS = 10 * 60_000L;
    static final long RETRY_MS = 30_000L;
    static final int BASE_RADIUS = 8;

    public record Marker(long pos, UUID placer) {}

    /** The decider's view of one chunk: surviving placed blocks, whether it is in a detected base, markers 3x3 around. */
    public record ChunkData(Map<Long, Placed> blocks, boolean base, List<Marker> markers) {}

    public record Lookup(boolean known, Placed placed, boolean baseBlock) {
        static final Lookup UNKNOWN = new Lookup(false, null, false);
    }

    @FunctionalInterface
    public interface Fetcher {
        CompletableFuture<ChunkData> fetch(String world, int cx, int cz);
    }

    private static final class Entry {
        volatile ChunkData data;
        volatile long fetchedAt;
        volatile long failedAt = Long.MIN_VALUE;
        volatile CompletableFuture<ChunkData> pending;
    }

    private final Fetcher fetcher;
    private final Function<UUID, OwnerId> ownerOfPlayer;
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();

    public ForeignBlocks(Fetcher fetcher, Function<UUID, OwnerId> ownerOfPlayer) {
        this.fetcher = fetcher;
        this.ownerOfPlayer = ownerOfPlayer;
    }

    /**
     * @param tile the block entity's recorded placer (or null)
     * @param fresh the chunk's fresh placement record (or null)
     */
    public Lookup lookup(String world, int x, int y, int z, Placed tile, Placed fresh, long now) {
        if (fresh != null && (tile == null || tile.placer().equals(fresh.placer()))) {
            // fresh blocks are breakable whatever surrounds them (anti-trap): no need to ask the decider
            return new Lookup(true, fresh, false);
        }
        ChunkData data = data(world, x >> 4, z >> 4, now);
        if (tile != null) {
            // an old sign or banner of someone else: until the decider answers, treat it as part of a base
            return new Lookup(true, tile, data == null || isBase(data, tile, x, y, z));
        }
        if (data == null) {
            return Lookup.UNKNOWN;
        }
        Placed p = data.blocks().get(PlacementTracker.pack(x, y, z));
        return new Lookup(true, p, p != null && isBase(data, p, x, y, z));
    }

    private boolean isBase(ChunkData data, Placed placed, int x, int y, int z) {
        if (data.base()) {
            return true;
        }
        OwnerId owner = ownerOfPlayer.apply(placed.placer());
        for (Marker m : data.markers()) {
            int[] p = PlacementTracker.unpack(m.pos());
            if (Math.abs(p[0] - x) <= BASE_RADIUS && Math.abs(p[1] - y) <= BASE_RADIUS && Math.abs(p[2] - z) <= BASE_RADIUS
                    && owner.equals(ownerOfPlayer.apply(m.placer()))) {
                return true;
            }
        }
        return false;
    }

    /** The cached chunk data, starting a fetch when missing or stale; null while unknown. */
    private ChunkData data(String world, int cx, int cz, long now) {
        Entry e = cache.computeIfAbsent(world + ":" + cx + ":" + cz, k -> new Entry());
        ChunkData d = e.data;
        boolean stale = d == null || now - e.fetchedAt >= TTL_MS;
        if (stale && e.pending == null && (e.failedAt == Long.MIN_VALUE || now - e.failedAt >= RETRY_MS)) {
            CompletableFuture<ChunkData> f;
            try {
                f = fetcher.fetch(world, cx, cz);
            } catch (RuntimeException ex) {
                f = CompletableFuture.failedFuture(ex);
            }
            e.pending = f;
            f.whenComplete((res, err) -> {
                if (err == null && res != null) {
                    e.data = res;
                    e.fetchedAt = now;
                    e.failedAt = Long.MIN_VALUE;
                } else {
                    e.failedAt = now;
                }
                e.pending = null;
            });
            d = e.data;
        }
        // a stale answer is still better than none while the new one is on its way
        return d;
    }

    /** The chunk data when it is (or will be) there; completes exceptionally when the decider fails. */
    public CompletableFuture<ChunkData> load(String world, int cx, int cz, long now) {
        ChunkData d = data(world, cx, cz, now);
        Entry e = cache.get(world + ":" + cx + ":" + cz);
        CompletableFuture<ChunkData> pending = e == null ? null : e.pending;
        if (pending != null) {
            return pending;
        }
        return d != null ? CompletableFuture.completedFuture(d) : CompletableFuture.failedFuture(new IllegalStateException("no data"));
    }

    /**
     * Is {@code (x,y,z)} within 8 blocks of a base marker that isn't the actor's? CHECKING while the decider's data for
     * the chunks around is missing.
     */
    public RaidRules.Verdict nearForeignBase(String world, int x, int y, int z, OwnerId actor, long now) {
        ChunkData data = data(world, x >> 4, z >> 4, now);
        if (data == null) {
            return RaidRules.Verdict.CHECKING;
        }
        for (Marker m : data.markers()) {
            int[] p = PlacementTracker.unpack(m.pos());
            if (Math.abs(p[0] - x) <= BASE_RADIUS && Math.abs(p[1] - y) <= BASE_RADIUS && Math.abs(p[2] - z) <= BASE_RADIUS
                    && !actor.equals(ownerOfPlayer.apply(m.placer()))) {
                return RaidRules.Verdict.DENY;
            }
        }
        return RaidRules.Verdict.ALLOW;
    }

    /** Whether the decider failed to answer for this chunk (and nothing older is known): it is down. */
    public boolean failing(String world, int cx, int cz) {
        Entry e = cache.get(world + ":" + cx + ":" + cz);
        return e != null && e.data == null && e.failedAt != Long.MIN_VALUE;
    }

    /** Start fetching a chunk's data if it is not there (a claimed player walks towards it). */
    public void prefetch(String world, int cx, int cz, long now) {
        data(world, cx, cz, now);
    }

    public void invalidate(String world, int cx, int cz) {
        cache.remove(world + ":" + cx + ":" + cz);
    }

    public void invalidateAll() {
        cache.clear();
    }

    /** Drop entries nobody asked about for a while (call every few minutes). */
    public void trim(long now) {
        cache.values().removeIf(e -> e.pending == null && now - Math.max(e.fetchedAt, e.failedAt) > 2 * TTL_MS);
    }
}
