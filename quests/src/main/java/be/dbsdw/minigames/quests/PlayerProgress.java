package be.dbsdw.minigames.quests;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the plugin itself remembers of a player: delivered items, claimed and announced quests, the pinned quest, the
 * daily/weekly quests handed out (with the values their goals started from) and the daily streak. Statistics are not
 * stored here: the server keeps them. Changed on the player's thread, read by the saver on another thread, so every
 * method is synchronized.
 *
 * <p>Story quests are keyed by their id; a daily or weekly quest by {@code <pool>@<period>:<id>} (see {@link #key}), so a
 * quest that comes back in a later period starts fresh.
 */
final class PlayerProgress {
    /** The quests handed out for one period of a pool. */
    record Assigned(String period, List<String> quests) {
        Assigned {
            quests = List.copyOf(quests);
        }
    }

    private final Map<String, Long> delivered = new HashMap<>();
    private final Set<String> claimed = new LinkedHashSet<>();
    private final Set<String> announced = new LinkedHashSet<>();
    private final Map<String, Long> baselines = new HashMap<>();
    private final Map<Quest.Pool, Assigned> assigned = new EnumMap<>(Quest.Pool.class);
    private String pinned;
    private int streak;
    private String streakDay;
    private boolean dirty;

    /** The progress key of a quest: its id, or {@code <pool>@<period>:<id>} for the period it was handed out in. */
    synchronized String key(Quest quest) {
        if (!quest.periodic()) {
            return quest.id();
        }
        Assigned now = assigned.get(quest.pool());
        return quest.pool().name().toLowerCase() + "@" + (now == null ? "" : now.period()) + ":" + quest.id();
    }

    private static String goalKey(String questKey, String goalId) {
        return questKey + "." + goalId;
    }

    synchronized long delivered(String questKey, String goalId) {
        return delivered.getOrDefault(goalKey(questKey, goalId), 0L);
    }

    synchronized void deliver(String questKey, String goalId, long amount) {
        delivered.merge(goalKey(questKey, goalId), amount, Long::sum);
        dirty = true;
    }

    synchronized long baseline(String questKey, String goalId) {
        return baselines.getOrDefault(goalKey(questKey, goalId), 0L);
    }

    synchronized boolean claimed(String questKey) {
        return claimed.contains(questKey);
    }

    /** Marks the quest claimed; false when it already was (a second click must not pay twice). */
    synchronized boolean claim(String questKey) {
        boolean added = claimed.add(questKey);
        dirty |= added;
        return added;
    }

    synchronized boolean announced(String questKey) {
        return announced.contains(questKey);
    }

    synchronized void announce(String questKey) {
        dirty |= announced.add(questKey);
    }

    synchronized String pinned() {
        return pinned;
    }

    synchronized void pin(String questId) {
        pinned = questId;
        dirty = true;
    }

    /** Story quests claimed (daily and weekly ones not counted). */
    synchronized int claimedCount() {
        return (int) claimed.stream().filter(k -> k.indexOf('@') < 0).count();
    }

    synchronized Assigned assigned(Quest.Pool pool) {
        return assigned.get(pool);
    }

    /**
     * Hands out a new period's quests with the start values of their counting goals ({@code questId.goalId} → raw
     * value), and forgets everything of the pool's older periods.
     */
    synchronized void assign(Quest.Pool pool, String period, List<String> quests, Map<String, Long> starts) {
        String prefix = pool.name().toLowerCase() + "@";
        delivered.keySet().removeIf(k -> k.startsWith(prefix));
        claimed.removeIf(k -> k.startsWith(prefix));
        announced.removeIf(k -> k.startsWith(prefix));
        baselines.keySet().removeIf(k -> k.startsWith(prefix));
        assigned.put(pool, new Assigned(period, quests));
        String questPrefix = prefix + period + ":";
        starts.forEach((goal, value) -> baselines.put(questPrefix + goal, value));
        dirty = true;
    }

    synchronized int streak() {
        return streak;
    }

    /** Counts a day on which every daily quest was claimed; returns the new streak. */
    synchronized int streakDay(String today, String yesterday) {
        if (today.equals(streakDay)) {
            return streak;
        }
        streak = yesterday.equals(streakDay) ? streak + 1 : 1;
        streakDay = today;
        dirty = true;
        return streak;
    }

    synchronized void reset() {
        delivered.clear();
        claimed.clear();
        announced.clear();
        baselines.clear();
        assigned.clear();
        pinned = null;
        streak = 0;
        streakDay = null;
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
        return new Data(Map.copyOf(delivered), Set.copyOf(claimed), Set.copyOf(announced), pinned,
                Map.copyOf(baselines), Map.copyOf(assigned), streak, streakDay);
    }

    synchronized void load(Data data) {
        delivered.putAll(data.delivered());
        claimed.addAll(data.claimed());
        announced.addAll(data.announced());
        pinned = data.pinned();
        baselines.putAll(data.baselines());
        assigned.putAll(data.assigned());
        streak = data.streak();
        streakDay = data.streakDay();
    }

    record Data(Map<String, Long> delivered, Set<String> claimed, Set<String> announced, String pinned,
                Map<String, Long> baselines, Map<Quest.Pool, Assigned> assigned, int streak, String streakDay) {
        Data(Map<String, Long> delivered, Set<String> claimed, Set<String> announced, String pinned) {
            this(delivered, claimed, announced, pinned, Map.of(), Map.of(), 0, null);
        }
    }
}
