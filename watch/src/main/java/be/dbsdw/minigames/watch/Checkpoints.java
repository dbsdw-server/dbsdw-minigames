package be.dbsdw.minigames.watch;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Builds the JSON a checkpoint sends to the decider. The plugin does the arithmetic (counts, maxima, ratios),
 * because one-pass decision models are weak at sums over many records; the model only weighs the summary.
 */
public final class Checkpoints {
    /** Flags listed one by one in a checkpoint; the summary covers all of them. */
    static final int LISTED_FLAGS = 30;

    private Checkpoints() {
    }

    public static String id(String server, UUID player, int sequence) {
        return server + "-" + player.toString().substring(0, 8) + "-" + sequence;
    }

    /**
     * The id with the watch's start time in it ({@code survival-86ba85d6-mbx3k2a1-2}): sequences restart at 1 for
     * every new watch of a player, and a reused id made the decider drop a real case as a duplicate.
     */
    public static String id(String server, UUID player, long epoch, int sequence) {
        if (epoch <= 0) {
            return id(server, player, sequence);
        }
        return server + "-" + player.toString().substring(0, 8) + "-" + Long.toString(epoch, 36) + "-" + sequence;
    }

    public static JsonObject build(String server, UUID id, String name, PlayerWatch.Batch batch, long now) {
        JsonObject root = new JsonObject();
        root.addProperty("id", id(server, id, batch.epoch(), batch.sequence()));
        root.addProperty("server", server);
        root.addProperty("uuid", id.toString());
        root.addProperty("player", name);
        root.addProperty("time", now);
        root.addProperty("level", batch.level().key());
        root.add("summary", summary(batch));
        JsonArray flags = new JsonArray();
        int from = Math.max(0, batch.flags().size() - LISTED_FLAGS);
        for (Flag f : batch.flags().subList(from, batch.flags().size())) {
            flags.add(flag(f));
        }
        root.add("flags", flags);
        return root;
    }

    static JsonObject summary(PlayerWatch.Batch batch) {
        Map<String, int[]> checks = new TreeMap<>();
        Map<String, String> categories = new TreeMap<>();
        Map<String, Integer> excuses = new TreeMap<>();
        TreeSet<String> experimental = new TreeSet<>();
        Stat ping = new Stat();
        Stat lagGap = new Stat();
        Stat tps = new Stat();
        Stat speedRatio = new Stat();
        Stat deltaY = new Stat();
        Stat reach = new Stat();
        Stat cps = new Stat();
        Stat yawSnap = new Stat();
        int airborne = 0;
        String brand = "unknown";
        int protocol = -1;
        TreeSet<String> gamemodes = new TreeSet<>();
        for (Flag f : batch.flags()) {
            int[] c = checks.computeIfAbsent(f.check(), k -> new int[3]);
            c[0]++;
            c[1] = Math.max(c[1], f.vl());
            c[2] = f.maxVl();
            categories.put(f.check(), f.category());
            if (f.experimental()) {
                experimental.add(f.check());
            }
            FlagContext x = f.context();
            for (String s : x.situation()) {
                excuses.merge(s, 1, Integer::sum);
            }
            if (x.ping() >= 0) {
                ping.add(x.ping());
            }
            if (x.ping() >= 0 && x.transactionPing() >= 0) {
                lagGap.add(Math.abs(x.transactionPing() - x.ping()));
            }
            tps.add(x.tps());
            if (x.maxSpeed() > 0) {
                speedRatio.add(x.horizontalSpeed() / x.maxSpeed());
            }
            deltaY.add(x.deltaY());
            reach.add(x.reach());
            cps.add(x.cps());
            yawSnap.add(x.yawSnap());
            if (!x.onGround()) {
                airborne++;
            }
            brand = x.brand();
            protocol = x.protocol() >= 0 ? x.protocol() : protocol;
            gamemodes.add(x.gamemode());
        }
        JsonObject s = new JsonObject();
        s.addProperty("flags", batch.flags().size() + batch.droppedFlags());
        JsonObject checkJson = new JsonObject();
        for (Map.Entry<String, int[]> e : checks.entrySet()) {
            JsonObject c = new JsonObject();
            c.addProperty("count", e.getValue()[0]);
            c.addProperty("max_vl", e.getValue()[1]);
            c.addProperty("punish_vl", e.getValue()[2]);
            c.addProperty("category", categories.get(e.getKey()));
            c.addProperty("experimental", experimental.contains(e.getKey()));
            checkJson.add(e.getKey(), c);
        }
        s.add("checks", checkJson);
        JsonObject excuseJson = new JsonObject();
        excuses.forEach(excuseJson::addProperty);
        s.add("excuses", excuseJson);
        JsonObject rates = new JsonObject();
        rates.addProperty("last_minute", batch.lastMinute());
        rates.addProperty("last_5_minutes", batch.last5Minutes());
        rates.addProperty("last_30_minutes", batch.last30Minutes());
        s.add("rates", rates);
        ping.put(s, "ping_avg", "ping_max");
        lagGap.put(s, null, "lag_gap_max");
        tps.putMin(s, "tps_min");
        speedRatio.put(s, null, "speed_ratio_max");
        deltaY.put(s, null, "delta_y_max");
        reach.put(s, null, "reach_max");
        cps.put(s, null, "cps_max");
        yawSnap.put(s, null, "yaw_snap_max");
        s.addProperty("airborne_flags", airborne);
        s.addProperty("brand", brand);
        s.addProperty("protocol", protocol);
        s.addProperty("gamemodes", String.join(",", gamemodes));
        return s;
    }

    static JsonObject flag(Flag f) {
        JsonObject o = new JsonObject();
        FlagContext x = f.context();
        o.addProperty("t", f.time());
        o.addProperty("check", f.check());
        o.addProperty("vl", f.vl());
        o.addProperty("info", f.info());
        o.addProperty("ping", x.ping());
        number(o, "speed", x.horizontalSpeed());
        number(o, "max_speed", x.maxSpeed());
        number(o, "dy", x.deltaY());
        o.addProperty("ground", x.onGround());
        number(o, "reach", x.reach());
        if (!x.situation().isEmpty()) {
            o.addProperty("situation", String.join(",", new TreeSet<>(x.situation())));
        }
        return o;
    }

    private static void number(JsonObject o, String key, double v) {
        if (Double.isFinite(v)) {
            o.addProperty(key, round(v));
        }
    }

    static double round(double v) {
        return Math.round(v * 1000) / 1000.0;
    }

    /** Running average, minimum and maximum, ignoring NaN. */
    private static final class Stat {
        private double sum;
        private double min = Double.POSITIVE_INFINITY;
        private double max = Double.NEGATIVE_INFINITY;
        private int n;

        void add(double v) {
            if (Double.isFinite(v)) {
                sum += v;
                min = Math.min(min, v);
                max = Math.max(max, v);
                n++;
            }
        }

        void put(JsonObject o, String avgKey, String maxKey) {
            if (n == 0) {
                return;
            }
            if (avgKey != null) {
                o.addProperty(avgKey, round(sum / n));
            }
            o.addProperty(maxKey, round(max));
        }

        void putMin(JsonObject o, String key) {
            if (n > 0) {
                o.addProperty(key, round(min));
            }
        }
    }
}
