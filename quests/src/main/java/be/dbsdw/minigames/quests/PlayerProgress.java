package be.dbsdw.minigames.quests;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * What the plugin itself remembers of a player: delivered items, claimed and announced quests, the pinned quest. Statistics are not stored here: the server keeps them. Changed on the player's thread, read by
 * the saver on another thread, so every method is synchronized.
 */
final class PlayerProgress {
    private final Map<String, Long> delivered = new HashMap<>();
    private final Set<String> claimed = new LinkedHashSet<>();
    private final Set<String> announced = new LinkedHashSet<>();
    private String pinned;
    private boolean dirty;

    private static String key(String questId, String goalId) {
        return questId + "." + goalId;
    }

    synchronized long delivered(String questId, String goalId) {
        return delivered.getOrDefault(key(questId, goalId), 0L);
    }

    synchronized void deliver(String questId, String goalId, long amount) {
        delivered.merge(key(questId, goalId), amount, Long::sum);
        dirty = true;
    }

    synchronized boolean claimed(String questId) {
        return claimed.contains(questId);
    }

    /** Marks the quest claimed; false when it already was (a second click must not pay twice). */
    synchronized boolean claim(String questId) {
        boolean added = claimed.add(questId);
        dirty |= added;
        return added;
    }

    synchronized boolean announced(String questId) {
        return announced.contains(questId);
    }

    synchronized void announce(String questId) {
        dirty |= announced.add(questId);
    }

    synchronized String pinned() {
        return pinned;
    }

    synchronized void pin(String questId) {
        pinned = questId;
        dirty = true;
    }

    synchronized int claimedCount() {
        return claimed.size();
    }

    synchronized void reset() {
        delivered.clear();
        claimed.clear();
        announced.clear();
        pinned = null;
        dirty = true;
    }

    /** A copy for saving, and clears the dirty flag; null when nothing changed since the last save. */
    synchronized Data takeIfDirty() {
        if (!dirty) {
            return null;
        }
        dirty = false;
        return data();
    }

    synchronized Data data() {
        return new Data(Map.copyOf(delivered), Set.copyOf(claimed), Set.copyOf(announced), pinned);
    }

    synchronized void load(Data data) {
        delivered.putAll(data.delivered());
        claimed.addAll(data.claimed());
        announced.addAll(data.announced());
        pinned = data.pinned();
    }

    record Data(Map<String, Long> delivered, Set<String> claimed, Set<String> announced, String pinned) {}
}
