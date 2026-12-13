package be.dbsdw.minigames.pulse;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * One player's visit to this server, from join to quit. Events (on the player's region thread), the sampler and the
 * async uploader all touch it, so counters are concurrent and the rest is guarded by the object's monitor.
 *
 * <p>Uploads always carry the running totals, so the decider simply overwrites; see pulse_store.py.
 */
final class Session {
    static final int MAX_MOMENTS = 300;
    static final int MAX_COUNTERS = 700;
    static final long LAST_TEN = 10 * 60_000L;
    static final long RAGE_WINDOW = 120_000L;
    static final long CONFUSED_WINDOW = 5 * 60_000L;
    /** Ping and tick timing are unreliable right after a join (the client is still loading): not judged yet. */
    static final long SETTLE = 30_000L;

    record Moment(long t, String kind, String detail) {}

    static final class Partner {
        final String name;
        final LongAdder nearSeconds = new LongAdder();
        final LongAdder messages = new LongAdder();

        Partner(String name) {
            this.name = name;
        }
    }

    final String id;
    final UUID uuid;
    final String name;
    final long start;
    private final Map<String, LongAdder> counters = new ConcurrentHashMap<>();
    private final Map<UUID, Partner> social = new ConcurrentHashMap<>();
    private final Map<String, String> snapStart = new ConcurrentHashMap<>();
    private final Map<String, String> snapEnd = new ConcurrentHashMap<>();
    private final Map<String, Long> statStart = new ConcurrentHashMap<>();
    private final Map<String, Long> statDelta = new ConcurrentHashMap<>();
    private final List<Moment> moments = new ArrayList<>();
    private final Deque<Long> failedCommands = new ArrayDeque<>();
    final AtomicLong activeSeconds = new AtomicLong();
    final AtomicLong afkSeconds = new AtomicLong();
    final AtomicLong aloneSeconds = new AtomicLong();
    private long aloneSince = -1;
    private long pingSum;
    private int pingSamples;
    private int pingMax;
    private double tpsMin = Double.NaN;
    private long lastDeath = -1;
    private int lastDeathDrops;
    private long lastLag = -1;
    private long lastConfused = -1;
    private String brand;
    private Integer protocol;
    private String locale;
    private String host;
    private Long end;
    private String quit;
    private String quitDetail;

    Session(String id, UUID uuid, String name, long start) {
        this.id = id;
        this.uuid = uuid;
        this.name = name;
        this.start = start;
    }

    // ------------------------------------------------------------------ recording
    void count(String key, long amount) {
        if (amount <= 0 || (counters.size() >= MAX_COUNTERS && !counters.containsKey(key))) {
            return;
        }
        counters.computeIfAbsent(key, k -> new LongAdder()).add(amount);
    }

    long counter(String key) {
        LongAdder a = counters.get(key);
        return a == null ? 0 : a.sum();
    }

    synchronized void moment(long t, String kind, String detail) {
        if (moments.size() >= MAX_MOMENTS) {
            moments.removeFirst();
        }
        moments.add(new Moment(t, kind, detail == null ? "" : detail));
    }

    synchronized List<Moment> moments() {
        return List.copyOf(moments);
    }

    void near(UUID partner, String partnerName, long seconds) {
        social.computeIfAbsent(partner, p -> new Partner(partnerName)).nearSeconds.add(seconds);
    }

    void messaged(UUID partner, String partnerName) {
        social.computeIfAbsent(partner, p -> new Partner(partnerName)).messages.increment();
    }

    void snapshotStart(Map<String, String> values) {
        snapStart.putAll(values);
    }

    void snapshotEnd(Map<String, String> values) {
        snapEnd.putAll(values);
    }

    void statsStart(Map<String, Long> values) {
        statStart.putAll(values);
    }

    /** Statistics at quit: the difference with the join values becomes {@code stat:*} counters. */
    void statsEnd(Map<String, Long> values) {
        for (Map.Entry<String, Long> e : values.entrySet()) {
            Long before = statStart.get(e.getKey());
            if (before != null && e.getValue() > before) {
                statDelta.put(e.getKey(), e.getValue() - before);
            }
        }
    }

    synchronized void client(String brand, Integer protocol, String locale, String host) {
        this.brand = brand;
        this.protocol = protocol;
        this.locale = locale;
        this.host = host;
    }

    /** The client brand arrives after the join; the sampler fills it in once it is known. */
    synchronized void brandIfMissing(String brand) {
        if (this.brand == null && brand != null && !brand.isBlank()) {
            this.brand = brand.length() > 60 ? brand.substring(0, 60) : brand;
        }
    }

    /** A 10-second sample from the sampler. Returns true when this sample is a lag spike worth a moment. */
    synchronized boolean sample(long now, int ping, double tps, boolean afk, boolean alone) {
        (afk ? afkSeconds : activeSeconds).addAndGet(10);
        if (now - start < SETTLE) {
            if (alone) {
                aloneSeconds.addAndGet(10);
            }
            return false;
        }
        pingSum += ping;
        pingSamples++;
        pingMax = Math.max(pingMax, ping);
        if (!Double.isNaN(tps)) {
            tpsMin = Double.isNaN(tpsMin) ? tps : Math.min(tpsMin, tps);
        }
        if (alone) {
            aloneSeconds.addAndGet(10);
            if (aloneSince < 0) {
                aloneSince = now;
            } else if (aloneSince > 0 && now - aloneSince >= 10 * 60_000L) {
                moment(now, "alone", "10+ min");
                aloneSince = 0; // once per stretch alone
            }
        } else {
            aloneSince = -1;
        }
        boolean lag = ping >= 500 || (!Double.isNaN(tps) && tps < 12);
        if (lag && (lastLag < 0 || now - lastLag > 120_000L)) {
            lastLag = now;
            moment(now, "lag_spike", ping >= 500 ? "ping " + ping + " ms" : "TPS " + Math.round(tps));
            return true;
        }
        if (lag) {
            lastLag = now;
        }
        return false;
    }

    synchronized void death(long now, String cause, int drops) {
        lastDeath = now;
        lastDeathDrops = drops;
        if (drops > 0) {
            moment(now, "death_loss", cause + ", " + drops + " items");
        }
    }

    /** A command that does not exist or is not allowed. Three within five minutes make a "confused" moment. */
    synchronized void failedCommand(long now, String label) {
        failedCommands.addLast(now);
        while (!failedCommands.isEmpty() && now - failedCommands.peekFirst() > CONFUSED_WINDOW) {
            failedCommands.removeFirst();
        }
        if (failedCommands.size() >= 3 && (lastConfused < 0 || now - lastConfused > 10 * 60_000L)) {
            lastConfused = now;
            moment(now, "confused", "/" + label);
        }
    }

    /** The player left: works out the frustration moments that only make sense at the end. */
    synchronized void finish(long now, String quit, String detail) {
        this.end = now;
        this.quit = quit;
        this.quitDetail = detail;
        if ("quit".equals(quit) && lastDeath > 0 && now - lastDeath <= RAGE_WINDOW && lastDeathDrops > 0) {
            moment(now, "rage_quit", ((now - lastDeath) / 1000) + " s after dying");
        }
        if (("quit".equals(quit) || "timeout".equals(quit)) && lastLag > 0 && now - lastLag <= RAGE_WINDOW) {
            moment(now, "lag_quit", ((now - lastLag) / 1000) + " s after lag");
        }
        if ("kick".equals(quit)) {
            moment(now, "kicked", detail);
        }
    }

    synchronized boolean finished() {
        return end != null;
    }

    // ------------------------------------------------------------------ upload
    synchronized JsonObject toJson(boolean last) {
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        o.addProperty("uuid", uuid.toString());
        o.addProperty("name", name);
        o.addProperty("start", start);
        if (end != null) {
            o.addProperty("end", end);
        }
        o.addProperty("final", last && end != null);
        if (quit != null) {
            o.addProperty("quit", quit);
        }
        if (quitDetail != null) {
            o.addProperty("quit_detail", quitDetail);
        }
        if (brand != null) {
            o.addProperty("brand", brand);
        }
        if (protocol != null) {
            o.addProperty("protocol", protocol);
        }
        if (locale != null) {
            o.addProperty("locale", locale);
        }
        if (host != null) {
            o.addProperty("host", host);
        }
        if (pingSamples > 0) {
            o.addProperty("ping_avg", pingSum / pingSamples);
            o.addProperty("ping_max", pingMax);
        }
        if (!Double.isNaN(tpsMin)) {
            o.addProperty("tps_min", Math.round(tpsMin * 10) / 10.0);
        }
        o.addProperty("active_s", activeSeconds.get());
        o.addProperty("afk_s", afkSeconds.get());
        o.addProperty("alone_s", aloneSeconds.get());
        JsonObject c = new JsonObject();
        counters.forEach((k, v) -> {
            long n = v.sum();
            if (n > 0) {
                c.addProperty(k, n);
            }
        });
        statDelta.forEach((k, v) -> c.addProperty("stat:" + k, v));
        o.add("counters", c);
        JsonArray ms = new JsonArray();
        long cut = end == null ? Long.MAX_VALUE : end - LAST_TEN;
        for (Moment m : moments) {
            JsonObject j = new JsonObject();
            j.addProperty("t", m.t());
            j.addProperty("kind", m.kind());
            j.addProperty("detail", m.detail());
            if (m.t() >= cut) {
                j.addProperty("last10", true);
            }
            ms.add(j);
        }
        o.add("moments", ms);
        JsonObject so = new JsonObject();
        social.forEach((id, p) -> {
            long near = p.nearSeconds.sum(), msgs = p.messages.sum();
            if (near > 0 || msgs > 0) {
                JsonObject j = new JsonObject();
                if (p.name != null) {
                    j.addProperty("name", p.name);
                }
                j.addProperty("near_s", near);
                j.addProperty("msgs", msgs);
                so.add(id.toString(), j);
            }
        });
        o.add("social", so);
        JsonObject snaps = new JsonObject();
        for (String key : union(snapStart.keySet(), snapEnd.keySet())) {
            JsonObject j = new JsonObject();
            if (snapStart.containsKey(key)) {
                j.addProperty("start", snapStart.get(key));
            }
            if (snapEnd.containsKey(key)) {
                j.addProperty("end", snapEnd.get(key));
            }
            snaps.add(key, j);
        }
        o.add("snapshots", snaps);
        return o;
    }

    private static List<String> union(java.util.Set<String> a, java.util.Set<String> b) {
        List<String> out = new ArrayList<>(a);
        for (String k : b) {
            if (!a.contains(k)) {
                out.add(k);
            }
        }
        return out;
    }
}
