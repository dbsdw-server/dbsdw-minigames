package be.dbsdw.minigames.collections;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * What the plugin remembers of a player: discovered entries (also those only seen in the inventory), levels claimed
 * and announced per entry, and completed categories. Synchronized: changed on the player's thread, saved on another.
 */
final class CollectionProgress {
    private final Set<String> discovered = new LinkedHashSet<>();
    private final Map<String, Integer> claimed = new HashMap<>();
    private final Map<String, Integer> announced = new HashMap<>();
    private final Set<String> categoriesClaimed = new LinkedHashSet<>();
    private boolean dirty;

    synchronized boolean discovered(String id) {
        return discovered.contains(id);
    }

    /** True when it was new. */
    synchronized boolean discover(String id) {
        boolean added = discovered.add(id);
        dirty |= added;
        return added;
    }

    synchronized int discoveredCount() {
        return discovered.size();
    }

    synchronized int claimed(String id) {
        return claimed.getOrDefault(id, 0);
    }

    /** Raises the claimed level from {@code from} to {@code to}; false when someone else already did (double click). */
    synchronized boolean claim(String id, int from, int to) {
        if (claimed.getOrDefault(id, 0) != from || to <= from) {
            return false;
        }
        claimed.put(id, to);
        dirty = true;
        return true;
    }

    synchronized int announced(String id) {
        return announced.getOrDefault(id, 0);
    }

    synchronized void announce(String id, int level) {
        if (announced.getOrDefault(id, 0) < level) {
            announced.put(id, level);
            dirty = true;
        }
    }

    synchronized boolean categoryClaimed(String key) {
        return categoriesClaimed.contains(key);
    }

    synchronized boolean claimCategory(String key) {
        boolean added = categoriesClaimed.add(key);
        dirty |= added;
        return added;
    }

    synchronized void reset() {
        discovered.clear();
        claimed.clear();
        announced.clear();
        categoriesClaimed.clear();
        dirty = true;
    }

    synchronized Data takeIfDirty() {
        if (!dirty) {
            return null;
        }
        dirty = false;
        return new Data(Set.copyOf(discovered), Map.copyOf(claimed), Map.copyOf(announced), Set.copyOf(categoriesClaimed));
    }

    synchronized void load(Data data) {
        discovered.addAll(data.discovered());
        claimed.putAll(data.claimed());
        announced.putAll(data.announced());
        categoriesClaimed.addAll(data.categories());
    }

    record Data(Set<String> discovered, Map<String, Integer> claimed, Map<String, Integer> announced, Set<String> categories) {}
}
