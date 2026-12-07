package be.dbsdw.minigames.watch;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Every Vulcan flag, with its context, on its way to the flag archive (cheats.dbsdw.com). Flags wait in memory
 * and are sent in batches by {@link #flush()}, called every few seconds from the async scheduler. A batch the
 * decider cannot take goes to a capped file and is sent again once the decider answers. Nothing here ever blocks
 * a game thread: {@link #add} only puts a small object on a lock-free queue.
 */
public final class FlagStream {
    static final int BATCH = 500;
    static final int MEMORY_MAX = 5_000;
    static final int INFO_MAX = 300;

    private final ConcurrentLinkedQueue<JsonObject> pending = new ConcurrentLinkedQueue<>();
    private final AtomicInteger size = new AtomicInteger();
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicLong sent = new AtomicLong();
    private final AtomicBoolean flushing = new AtomicBoolean();
    private final DiskQueue backlog;
    private final Supplier<Decider> decider;
    private final Supplier<String> server;
    private final Logger log;
    private volatile boolean down;
    private volatile long lastBacklogTry;

    /**
     * @param backlogFile batches waiting for the decider, one per line
     * @param backlogMax  batches kept on disk at most (each up to {@link #BATCH} flags); the oldest go first
     */
    public FlagStream(Path backlogFile, int backlogMax, Supplier<Decider> decider, Supplier<String> server,
                      Logger log) {
        this.backlog = new DiskQueue(backlogFile, backlogMax);
        this.decider = decider;
        this.server = server;
        this.log = log;
    }

    /** Queues one flag. Safe from any thread; drops the oldest flag when memory is full. */
    public void add(UUID id, String name, Flag flag) {
        pending.add(toJson(id, name, flag));
        if (size.incrementAndGet() > MEMORY_MAX && pending.poll() != null) {
            size.decrementAndGet();
            dropped.incrementAndGet();
        }
    }

    /** Flags waiting in memory. */
    public int waiting() {
        return size.get();
    }

    public long sent() {
        return sent.get();
    }

    public long dropped() {
        return dropped.get();
    }

    public boolean down() {
        return down;
    }

    /**
     * Sends what is waiting (in batches of {@link #BATCH}), then, if the decider answered, the backlog on disk.
     * Overlapping calls return at once. The returned future completes when this round is over.
     */
    public CompletableFuture<Void> flush() {
        if (!flushing.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(null);
        }
        List<JsonObject> batches = new ArrayList<>();
        JsonArray current = new JsonArray();
        JsonObject flag;
        while ((flag = pending.poll()) != null) {
            size.decrementAndGet();
            current.add(flag);
            if (current.size() >= BATCH) {
                batches.add(batch(current));
                current = new JsonArray();
            }
        }
        if (!current.isEmpty()) {
            batches.add(batch(current));
        }
        return sendAll(batches, 0, false).whenComplete((ok, error) -> flushing.set(false));
    }

    private JsonObject batch(JsonArray flags) {
        JsonObject b = new JsonObject();
        b.addProperty("server", server.get());
        b.add("flags", flags);
        return b;
    }

    /** Sends batches one after another; on the first failure the rest go to the backlog. */
    private CompletableFuture<Void> sendAll(List<JsonObject> batches, int index, boolean fromBacklog) {
        if (index >= batches.size()) {
            // While the archive is down the backlog is tried once a minute, not on every flush.
            long now = System.currentTimeMillis();
            if (fromBacklog || (down && now - lastBacklogTry < 60_000)) {
                return CompletableFuture.completedFuture(null);
            }
            lastBacklogTry = now;
            return sendBacklog();
        }
        JsonObject b = batches.get(index);
        return decider.get().flags(b).handle((ok, error) -> error).thenCompose(error -> {
            if (error == null) {
                sent.addAndGet(b.getAsJsonArray("flags").size());
                if (down) {
                    log.info("Flag archive reachable again.");
                }
                down = false;
                return sendAll(batches, index + 1, fromBacklog);
            }
            if (refusedForGood(error)) {
                // A bad request will never pass: drop this batch instead of looping on it.
                log.warning("Flag archive refused a batch of " + b.getAsJsonArray("flags").size() + " flags: "
                        + error.getMessage());
                return sendAll(batches, index + 1, fromBacklog);
            }
            if (!down) {
                log.warning("Flag archive unreachable, keeping flags on disk: " + error.getMessage());
            }
            down = true;
            keep(batches.subList(index, batches.size()));
            return CompletableFuture.completedFuture(null);
        });
    }

    private CompletableFuture<Void> sendBacklog() {
        List<String> lines;
        try {
            lines = backlog.drain();
        } catch (IOException e) {
            log.log(Level.WARNING, "Cannot read the flag backlog", e);
            return CompletableFuture.completedFuture(null);
        }
        List<JsonObject> batches = new ArrayList<>();
        for (String line : lines) {
            try {
                batches.add(JsonParser.parseString(line).getAsJsonObject());
            } catch (RuntimeException e) {
                log.warning("Skipping a broken line in the flag backlog");
            }
        }
        return sendAll(batches, 0, true);
    }

    private void keep(List<JsonObject> batches) {
        try {
            backlog.addAll(batches.stream().map(JsonObject::toString).toList());
        } catch (IOException e) {
            batches.forEach(b -> dropped.addAndGet(b.getAsJsonArray("flags").size()));
            log.log(Level.WARNING, "Cannot keep flags on disk", e);
        }
    }

    /** Batches waiting on disk. */
    public int backlog() {
        try {
            return backlog.size();
        } catch (IOException e) {
            return -1;
        }
    }

    static boolean refusedForGood(Throwable error) {
        String message = String.valueOf(error.getMessage());
        return message.matches("(?s).*answered HTTP 4(?!08|29)\\d\\d.*");
    }

    /** The archive's form of a flag; unknown numbers are left out. */
    static JsonObject toJson(UUID id, String name, Flag flag) {
        FlagContext c = flag.context();
        JsonObject o = new JsonObject();
        o.addProperty("t", flag.time());
        o.addProperty("uuid", id.toString());
        o.addProperty("player", name);
        o.addProperty("check", flag.check());
        o.addProperty("category", flag.category());
        o.addProperty("vl", flag.vl());
        o.addProperty("max_vl", flag.maxVl());
        if (flag.experimental()) {
            o.addProperty("experimental", true);
        }
        String info = flag.info() == null ? "" : flag.info();
        o.addProperty("info", info.length() > INFO_MAX ? info.substring(0, INFO_MAX) : info);
        if (c.ping() >= 0) {
            o.addProperty("ping", c.ping());
        }
        if (c.transactionPing() >= 0) {
            o.addProperty("tping", c.transactionPing());
        }
        num(o, "tps", c.tps());
        o.addProperty("brand", c.brand());
        if (c.protocol() >= 0) {
            o.addProperty("protocol", c.protocol());
        }
        o.addProperty("gamemode", c.gamemode());
        JsonArray situation = new JsonArray();
        c.situation().stream().sorted().forEach(situation::add);
        o.add("situation", situation);
        num(o, "speed", c.horizontalSpeed());
        num(o, "max_speed", c.maxSpeed());
        num(o, "dy", c.deltaY());
        o.addProperty("ground", c.onGround());
        num(o, "reach", c.reach());
        num(o, "cps", c.cps());
        num(o, "yaw_snap", c.yawSnap());
        if (!"unknown".equals(c.world())) {
            o.addProperty("world", c.world());
        }
        num(o, "x", c.x());
        num(o, "y", c.y());
        num(o, "z", c.z());
        return o;
    }

    private static void num(JsonObject o, String key, double v) {
        if (!Double.isNaN(v) && !Double.isInfinite(v)) {
            o.addProperty(key, Checkpoints.round(v));
        }
    }
}
