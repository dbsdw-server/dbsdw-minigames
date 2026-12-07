package be.dbsdw.minigames.watch;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The blocks around a case, for the 3D replay on cheats.dbsdw.com. Without Bukkit types: {@link Box} picks
 * the area from the recording, {@link #encode} turns block states into a palette plus run-length encoded
 * indices. Index 0 is air, index 1 is "unknown" (a chunk that was not loaded or belongs to another region).
 *
 * <p>JSON form: {@code {"origin": [x, y, z], "size": [sx, sy, sz], "palette": ["air", "?", ...],
 * "rle": [index, count, index, count, ...]}}, with blocks in x-fastest, then z, then y order.
 */
public final class BlockSnapshot {
    public static final String AIR = "air";
    public static final String UNKNOWN = "?";
    static final int MARGIN = 8;
    static final int MIN = 33;
    static final int MAX_XZ = 64;
    static final int MAX_Y = 48;

    private BlockSnapshot() {
    }

    /** What the encoder reads; returns a block state such as {@code minecraft:oak_stairs[facing=east]}, or null. */
    @FunctionalInterface
    public interface Source {
        String state(int x, int y, int z);
    }

    /** An axis-aligned area of whole blocks, {@code min} inclusive, {@code size} blocks wide. */
    public record Box(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ) {
        public int maxX() {
            return minX + sizeX - 1;
        }

        public int maxY() {
            return minY + sizeY - 1;
        }

        public int maxZ() {
            return minZ + sizeZ - 1;
        }

        public long volume() {
            return (long) sizeX * sizeY * sizeZ;
        }

        /**
         * The area for a recording: its bounding box plus a margin, at least {@link #MIN} blocks around the
         * player's current position, at most {@link #MAX_XZ}×{@link #MAX_Y}×{@link #MAX_XZ}, clamped to the
         * world's build height. When the path is longer than the cap, the box centres on the middle of the path
         * (the median position, so a single teleport cannot drag it away).
         *
         * @param rows the recording, rows of {@code [t, x, y, z, ...]}
         */
        public static Box around(JsonArray rows, double px, double py, double pz, int worldMinY, int worldMaxY) {
            List<double[]> points = new ArrayList<>();
            for (JsonElement e : rows) {
                if (e.isJsonArray() && e.getAsJsonArray().size() >= 4) {
                    JsonArray r = e.getAsJsonArray();
                    points.add(new double[] {r.get(1).getAsDouble(), r.get(2).getAsDouble(), r.get(3).getAsDouble()});
                }
            }
            points.add(new double[] {px, py, pz});
            int[] x = axis(points, 0, MAX_XZ);
            int[] y = axis(points, 1, MAX_Y);
            int[] z = axis(points, 2, MAX_XZ);
            int minY = Math.max(worldMinY, y[0]);
            int maxY = Math.min(worldMaxY, y[0] + y[1] - 1);
            if (maxY < minY) {
                minY = Math.max(worldMinY, Math.min(worldMaxY, (int) Math.floor(py)));
                maxY = minY;
            }
            return new Box(x[0], minY, z[0], x[1], maxY - minY + 1, z[1]);
        }

        /** {min, size} on one axis. */
        private static int[] axis(List<double[]> points, int k, int cap) {
            double lo = Double.MAX_VALUE;
            double hi = -Double.MAX_VALUE;
            double[] values = new double[points.size()];
            for (int i = 0; i < points.size(); i++) {
                double v = points.get(i)[k];
                values[i] = v;
                lo = Math.min(lo, v);
                hi = Math.max(hi, v);
            }
            int here = (int) Math.floor(points.getLast()[k]);
            int min = Math.min((int) Math.floor(lo) - MARGIN, here - MIN / 2);
            int max = Math.max((int) Math.floor(hi) + MARGIN, here + MIN / 2);
            int size = max - min + 1;
            if (size > cap) {
                Arrays.sort(values);
                int centre = (int) Math.floor(values[values.length / 2]);
                min = centre - cap / 2;
                size = cap;
            }
            return new int[] {min, size};
        }
    }

    /** Reads every block in the box and encodes it. */
    public static JsonObject encode(Box box, Source source) {
        Map<String, Integer> index = new HashMap<>();
        List<String> palette = new ArrayList<>();
        palette.add(AIR);
        palette.add(UNKNOWN);
        index.put(AIR, 0);
        index.put(UNKNOWN, 1);
        JsonArray rle = new JsonArray();
        int run = -1;
        int count = 0;
        for (int y = box.minY(); y <= box.maxY(); y++) {
            for (int z = box.minZ(); z <= box.maxZ(); z++) {
                for (int x = box.minX(); x <= box.maxX(); x++) {
                    String state = normalise(source.state(x, y, z));
                    Integer i = index.get(state);
                    if (i == null) {
                        i = palette.size();
                        palette.add(state);
                        index.put(state, i);
                    }
                    if (i == run) {
                        count++;
                    } else {
                        if (count > 0) {
                            rle.add(run);
                            rle.add(count);
                        }
                        run = i;
                        count = 1;
                    }
                }
            }
        }
        if (count > 0) {
            rle.add(run);
            rle.add(count);
        }
        JsonObject o = new JsonObject();
        JsonArray origin = new JsonArray();
        origin.add(box.minX());
        origin.add(box.minY());
        origin.add(box.minZ());
        JsonArray size = new JsonArray();
        size.add(box.sizeX());
        size.add(box.sizeY());
        size.add(box.sizeZ());
        JsonArray names = new JsonArray();
        palette.forEach(names::add);
        o.add("origin", origin);
        o.add("size", size);
        o.add("palette", names);
        o.add("rle", rle);
        return o;
    }

    /** Drops the {@code minecraft:} prefix and folds every kind of air into {@link #AIR}. */
    static String normalise(String state) {
        if (state == null) {
            return UNKNOWN;
        }
        String s = state.startsWith("minecraft:") ? state.substring("minecraft:".length()) : state;
        if (s.equals("air") || s.equals("cave_air") || s.equals("void_air")) {
            return AIR;
        }
        return s;
    }
}
