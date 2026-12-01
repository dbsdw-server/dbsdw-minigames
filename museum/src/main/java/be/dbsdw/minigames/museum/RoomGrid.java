package be.dbsdw.minigames.museum;

/**
 * Where room {@code n} lies in the museum dimension: 64 rooms per row, 256 blocks apart, so every room sits alone
 * inside one Folia region section (16 x 16 chunks) and two rooms never share a region thread.
 */
final class RoomGrid {
    static final int SPACING = 256;
    static final int PER_ROW = 64;
    /** Offset of the room's corner inside its cell: the 61-block room stays well inside one region section. */
    static final int OFFSET = 96;

    private RoomGrid() {}

    static int x(int room) {
        return (room % PER_ROW) * SPACING + OFFSET;
    }

    static int z(int room) {
        return (room / PER_ROW) * SPACING + OFFSET;
    }

    /** The room whose cell holds this block position, or -1 outside the grid. */
    static int roomAt(int x, int z) {
        int gx = Math.floorDiv(x, SPACING);
        int gz = Math.floorDiv(z, SPACING);
        if (gx < 0 || gx >= PER_ROW || gz < 0) {
            return -1;
        }
        return gz * PER_ROW + gx;
    }
}
