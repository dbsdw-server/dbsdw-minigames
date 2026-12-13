package be.dbsdw.minigames.quests;

import be.dbsdw.minigames.progress.Rank;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Every quest, in file order, by id and by tier, plus the unlock rule. */
final class QuestBook {
    private final Map<String, Quest> byId = new LinkedHashMap<>();
    private final Map<Rank, List<Quest>> byTier = new EnumMap<>(Rank.class);
    private final Map<Quest.Pool, List<Quest>> byPool = new EnumMap<>(Quest.Pool.class);
    private final Map<Rank, Integer> unlockPercent = new EnumMap<>(Rank.class);

    /** {@code unlockPercent}: per tier, the percentage of the tier below that must be complete to open it (0 when absent). */
    QuestBook(Collection<Quest> quests, Map<Rank, Integer> unlockPercent) {
        unlockPercent.forEach((tier, percent) -> {
            if (percent < 0 || percent > 100) {
                throw new IllegalArgumentException("unlock-percent for " + tier.key() + " must be 0-100, not " + percent);
            }
            this.unlockPercent.put(tier, percent);
        });
        for (Rank tier : Rank.values()) {
            byTier.put(tier, new ArrayList<>());
        }
        for (Quest.Pool pool : Quest.Pool.values()) {
            byPool.put(pool, new ArrayList<>());
        }
        for (Quest quest : quests) {
            if (byId.putIfAbsent(quest.id(), quest) != null) {
                throw new IllegalArgumentException("quest id " + quest.id() + " is used twice");
            }
            byPool.get(quest.pool()).add(quest);
            if (!quest.periodic()) {
                byTier.get(quest.tier()).add(quest);
            }
        }
    }

    Quest quest(String id) {
        return id == null ? null : byId.get(id);
    }

    Collection<Quest> all() {
        return byId.values();
    }

    /** How many story quests there are (daily and weekly ones not counted). */
    int storyCount() {
        return byPool.get(Quest.Pool.STORY).size();
    }

    /** The story quests of a tier. */
    List<Quest> tier(Rank tier) {
        return List.copyOf(byTier.get(tier));
    }

    /** Every quest of a pool (story, daily or weekly). */
    List<Quest> pool(Quest.Pool pool) {
        return List.copyOf(byPool.get(pool));
    }

    /** Quests of the tier below a player must complete before a tier opens: the tier's percentage, rounded up. */
    int needed(Rank tier) {
        Rank previous = tier.previous();
        if (previous == null) {
            return 0;
        }
        int size = byTier.get(previous).size();
        return (int) Math.ceil(size * unlockPercent.getOrDefault(tier, 0) / 100.0);
    }
}
