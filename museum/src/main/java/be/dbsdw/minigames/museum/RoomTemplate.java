package be.dbsdw.minigames.museum;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

/**
 * The room build (room.txt, exported by tools/maps/museum_export.py): size, floor height, the arrival point and the
 * blocks as runs along x. {@link #version()} is a checksum of the file: when the build changes, rooms are rebuilt.
 */
final class RoomTemplate {
    /** A palette entry: the block state and whether it hangs on other blocks (placed in the second pass). */
    record State(String data, boolean late) {}

    /** {@code length} blocks of palette entry {@code state} from (x, y, z) going +x. */
    record Run(int x, int y, int z, int length, int state) {}

    int sx;
    int sy;
    int sz;
    int floor;
    double[] spawn = new double[4];
    int[] guide = new int[3];
    int[] head = new int[3];
    final List<State> palette = new ArrayList<>();
    final List<Run> runs = new ArrayList<>();
    private int version;

    static RoomTemplate load(InputStream in) throws IOException {
        byte[] bytes = in.readAllBytes();
        CRC32 crc = new CRC32();
        crc.update(bytes);
        RoomTemplate t = parse(new String(bytes, StandardCharsets.UTF_8));
        // never 0: 0 means "not built yet" in RoomData
        t.version = (int) crc.getValue() | 1;
        return t;
    }

    static RoomTemplate parse(String text) throws IOException {
        RoomTemplate t = new RoomTemplate();
        List<State> states = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new StringReader(text))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                String[] p = line.split(" ");
                switch (p[0]) {
                    case "size" -> {
                        t.sx = Integer.parseInt(p[1]);
                        t.sy = Integer.parseInt(p[2]);
                        t.sz = Integer.parseInt(p[3]);
                    }
                    case "floor" -> t.floor = Integer.parseInt(p[1]);
                    case "spawn" -> {
                        for (int i = 0; i < 4; i++) {
                            t.spawn[i] = Double.parseDouble(p[i + 1]);
                        }
                    }
                    case "guide" -> t.guide = ints(p);
                    case "head" -> t.head = ints(p);
                    case "p" -> {
                        int index = Integer.parseInt(p[1]);
                        while (states.size() <= index) {
                            states.add(null);
                        }
                        states.set(index, new State(p[3], p[2].equals("1")));
                    }
                    case "r" -> t.runs.add(new Run(Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]),
                            Integer.parseInt(p[4]), Integer.parseInt(p[5])));
                    default -> throw new IOException("room.txt: unknown line " + line);
                }
            }
        }
        t.palette.addAll(states);
        return t;
    }

    private static int[] ints(String[] p) {
        return new int[] {Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3])};
    }

    int version() {
        return version;
    }

    int blockCount() {
        return runs.stream().mapToInt(Run::length).sum();
    }
}
