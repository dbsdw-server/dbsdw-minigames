package be.dbsdw.minigames.museum;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One player's museum data: their room number, what is on display (the real items, as bytes), and where they came
 * from when they entered a museum. The stored bytes are the truth; frames and stands only show copies.
 * All methods are synchronized: a donation and a take-back of the same exhibit can never interleave.
 */
final class RoomData {
    /** A donated item: {@code ItemStack#serializeAsBytes} of exactly one item, and when it was donated (epoch ms). */
    record Stored(byte[] item, long time) {}

    /** Where to send a player back to when they leave a museum. */
    record Return(String world, double x, double y, double z, float yaw, float pitch) {}

    private final Map<String, Stored> exhibits = new LinkedHashMap<>();
    private int room = -1;
    private int builtVersion;
    private Return back;

    synchronized int room() {
        return room;
    }

    synchronized void room(int room) {
        this.room = room;
    }

    synchronized int builtVersion() {
        return builtVersion;
    }

    synchronized void builtVersion(int version) {
        this.builtVersion = version;
    }

    synchronized Return back() {
        return back;
    }

    synchronized void back(Return back) {
        this.back = back;
    }

    /** Puts an item on display; false when the exhibit already holds one. */
    synchronized boolean donate(String id, byte[] item, long time) {
        if (exhibits.containsKey(id)) {
            return false;
        }
        exhibits.put(id, new Stored(item.clone(), time));
        return true;
    }

    /** Takes the item off display and returns it, or null when the exhibit is empty. */
    synchronized byte[] take(String id) {
        Stored stored = exhibits.remove(id);
        return stored == null ? null : stored.item();
    }

    synchronized Stored get(String id) {
        return exhibits.get(id);
    }

    synchronized Map<String, Stored> snapshot() {
        return new LinkedHashMap<>(exhibits);
    }

    /** Sum of the points of every filled exhibit the book still has. */
    synchronized int score(ExhibitBook book) {
        int score = 0;
        for (String id : exhibits.keySet()) {
            Exhibit e = book.get(id);
            if (e != null) {
                score += e.points();
            }
        }
        return score;
    }

    synchronized int filled(ExhibitBook book) {
        return (int) exhibits.keySet().stream().filter(id -> book.get(id) != null).count();
    }
}
