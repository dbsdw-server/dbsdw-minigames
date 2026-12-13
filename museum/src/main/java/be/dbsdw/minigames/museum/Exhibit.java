package be.dbsdw.minigames.museum;

import java.util.List;

/**
 * One place in the room that shows one item. Positions are room coordinates (add the room's origin).
 *
 * @param facing     frame direction ({@code north}, {@code up}, ...) or the way a block exhibit faces; may be null
 * @param hits       blocks that count as clicking this exhibit (glass of the case, sign, pedestal, jukebox)
 * @param sign       the sign that names the exhibit, or null
 * @param slot       armour stand slot ({@code head}, {@code chest}, {@code legs}, {@code feet}, {@code hand},
 *                   {@code offhand}) for {@link Kind#STAND}, else null
 * @param stand      the stand this slot belongs to (several exhibits share one stand), else null
 * @param label      entity id of the mob a trophy comes from, or null
 */
record Exhibit(String id, Kind kind, int[] pos, String facing, String accepts, int points, String wing, List<int[]> hits,
               int[] sign, String signFacing, String slot, String stand, String label, float yaw) {

    enum Kind { FRAME, BLOCK, STAND }

    /** The last part of the id: the material for most exhibits, the slot or rack kind for the armoury. */
    String shortName() {
        return id.substring(id.lastIndexOf('.') + 1);
    }
}
