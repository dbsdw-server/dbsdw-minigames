package be.dbsdw.minigames.watch;

import com.google.gson.JsonArray;

/**
 * A ring buffer of one player's motion, one sample per tick: position, rotation, velocity, ground state,
 * swing and attack. Written by the player's region thread, read when a case is escalated.
 */
public final class MotionRecorder {
    /** Values per sample: t, x, y, z, yaw, pitch, vx, vy, vz, ground, swing, attack, target dx/dy/dz, setback. */
    static final int WIDTH = 16;

    private final double[] data;
    private final int capacity;
    private int next;
    private int size;
    private boolean swing;
    private double[] attack;
    private boolean setback;

    public MotionRecorder(int capacity) {
        this.capacity = Math.max(1, capacity);
        this.data = new double[this.capacity * WIDTH];
    }

    /** Marks a swing for the next sample. */
    public synchronized void swing() {
        swing = true;
    }

    /** Marks a Vulcan setback (the server pulled the player back) for the next sample. */
    public synchronized void setback() {
        setback = true;
    }

    /** Marks an attack on a target at this offset from the attacker's eyes, for the next sample. */
    public synchronized void attack(double dx, double dy, double dz) {
        attack = new double[] {dx, dy, dz};
    }

    public synchronized void sample(long time, double x, double y, double z, float yaw, float pitch,
                                    double vx, double vy, double vz, boolean ground) {
        int o = next * WIDTH;
        data[o] = time;
        data[o + 1] = x;
        data[o + 2] = y;
        data[o + 3] = z;
        data[o + 4] = yaw;
        data[o + 5] = pitch;
        data[o + 6] = vx;
        data[o + 7] = vy;
        data[o + 8] = vz;
        data[o + 9] = ground ? 1 : 0;
        data[o + 10] = swing ? 1 : 0;
        data[o + 11] = attack != null ? 1 : 0;
        data[o + 12] = attack != null ? attack[0] : 0;
        data[o + 13] = attack != null ? attack[1] : 0;
        data[o + 14] = attack != null ? attack[2] : 0;
        data[o + 15] = setback ? 1 : 0;
        swing = false;
        attack = null;
        setback = false;
        next = (next + 1) % capacity;
        size = Math.min(size + 1, capacity);
    }

    public synchronized int size() {
        return size;
    }

    /** The samples, oldest first, as arrays of {@link #WIDTH} numbers rounded to 3 decimals. */
    public synchronized JsonArray toJson() {
        JsonArray out = new JsonArray();
        int start = (next - size + capacity) % capacity;
        for (int i = 0; i < size; i++) {
            int o = ((start + i) % capacity) * WIDTH;
            JsonArray row = new JsonArray();
            row.add((long) data[o]);
            for (int k = 1; k < WIDTH; k++) {
                row.add(Checkpoints.round(data[o + k]));
            }
            out.add(row);
        }
        return out;
    }
}
