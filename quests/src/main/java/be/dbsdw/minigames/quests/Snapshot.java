package be.dbsdw.minigames.quests;

import be.dbsdw.minigames.progress.Rank;

import be.dbsdw.minigames.progress.StatSource;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Everything the menus and the tracker need about one player at one moment: each goal's progress, each quest's state,
 * which tiers are open and the player's level. Built in one pass over the quest book.
 */
final class Snapshot {
    enum State { LOCKED, ACTIVE, READY, CLAIMED }

    private final Map<String, long[]> goals = new HashMap<>();
    private final Map<String, State> states = new HashMap<>();
    private final Map<Rank, Boolean> open = new EnumMap<>(Rank.class);
    private final Map<Rank, Integer> complete = new EnumMap<>(Rank.class);
    private final QuestBook book;
    private final List<Quest> periodic = new java.util.ArrayList<>();

    private Snapshot(QuestBook book) {
        this.book = book;
    }

    /**
     * {@code rank} is the player's rank from DbsdwProgress: every tier up to it is open at once (a grinder starts at
     * their level). Higher tiers open the quest way: enough quests of the tier below complete.
     */
    static Snapshot of(QuestBook book, PlayerProgress progress, StatSource stats, Rank rank) {
        Snapshot snapshot = new Snapshot(book);
        boolean previousOpen = true;
        for (Rank tier : Rank.values()) {
            Rank previous = tier.previous();
            boolean tierOpen = previous == null || tier.ordinal() <= rank.ordinal()
                    || previousOpen && snapshot.complete.getOrDefault(previous, 0) >= book.needed(tier);
            snapshot.open.put(tier, tierOpen);
            int done = 0;
            for (Quest quest : book.tier(tier)) {
                State state = snapshot.evaluate(quest, progress, stats, tierOpen);
                if (state == State.READY || state == State.CLAIMED) {
                    done++;
                }
            }
            snapshot.complete.put(tier, done);
            previousOpen = tierOpen;
        }
        for (Quest.Pool pool : List.of(Quest.Pool.DAILY, Quest.Pool.WEEKLY)) {
            PlayerProgress.Assigned assigned = progress.assigned(pool);
            if (assigned != null) {
                for (String id : assigned.quests()) {
                    Quest quest = book.quest(id);
                    if (quest != null && quest.pool() == pool) {
                        snapshot.evaluate(quest, progress, stats, true);
                        snapshot.periodic.add(quest);
                    }
                }
            }
        }
        return snapshot;
    }

    private State evaluate(Quest quest, PlayerProgress progress, StatSource stats, boolean open) {
        String key = progress.key(quest);
        long[] values = new long[quest.goals().size()];
        boolean all = true;
        for (int i = 0; i < values.length; i++) {
            Goal goal = quest.goals().get(i);
            values[i] = current(quest, goal, progress, stats);
            all &= values[i] >= goal.amount();
        }
        goals.put(quest.id(), values);
        State state;
        if (progress.claimed(key)) {
            state = State.CLAIMED;
        } else if (!open) {
            state = State.LOCKED;
        } else {
            state = all ? State.READY : State.ACTIVE;
        }
        states.put(quest.id(), state);
        return state;
    }

    /** A goal's progress, capped at its amount. */
    static long current(Quest quest, Goal goal, PlayerProgress progress, StatSource stats) {
        String key = progress.key(quest);
        long value = switch (goal.kind()) {
            case STAT, COUNTER -> {
                long raw = raw(goal, stats);
                if (quest.periodic()) {
                    raw -= progress.baseline(key, goal.id());
                }
                yield raw / goal.per();
            }
            case ADVANCEMENT -> stats.advancement(goal.subject()) ? 1 : 0;
            case DELIVER -> progress.delivered(key, goal.id());
            case LEVEL -> stats.level();
            case WEAR -> stats.wearing(goal.subjects(), goal.enchant(), goal.enchantLevel());
            case ENCHANT -> stats.enchantment(goal.enchant());
        };
        return Math.min(Math.max(0, value), goal.amount());
    }

    /** The raw (undivided) value of a stat or counter goal, summed over its subjects. */
    static long raw(Goal goal, StatSource stats) {
        if (goal.kind() == Goal.Kind.COUNTER) {
            long sum = 0;
            for (String subject : goal.subjects()) {
                sum += stats.counter(subject);
            }
            return sum;
        }
        if (goal.subjects().isEmpty()) {
            return stats.statistic(goal.stat(), null);
        }
        long sum = 0;
        for (String subject : goal.subjects()) {
            sum += stats.statistic(goal.stat(), subject);
        }
        return sum;
    }

    /** The daily and weekly quests handed out for the current periods, in pool order. */
    List<Quest> periodic(Quest.Pool pool) {
        return periodic.stream().filter(q -> q.pool() == pool).toList();
    }

    State state(Quest quest) {
        return states.getOrDefault(quest.id(), State.LOCKED);
    }

    long goal(Quest quest, int index) {
        long[] values = goals.get(quest.id());
        return values == null ? 0 : values[index];
    }

    /** The quest's overall progress, 0..1: the mean of its goals' fractions. */
    double fraction(Quest quest) {
        if (state(quest) == State.CLAIMED || state(quest) == State.READY) {
            return 1;
        }
        double sum = 0;
        List<Goal> list = quest.goals();
        for (int i = 0; i < list.size(); i++) {
            sum += (double) goal(quest, i) / list.get(i).amount();
        }
        return sum / list.size();
    }

    boolean open(Rank tier) {
        return open.getOrDefault(tier, false);
    }

    /** Quests of the tier that are complete (ready or claimed). */
    int complete(Rank tier) {
        return complete.getOrDefault(tier, 0);
    }

    /** The highest open tier. */
    Rank level() {
        Rank level = Rank.BEGINNER;
        for (Rank tier : Rank.values()) {
            if (open(tier)) {
                level = tier;
            }
        }
        return level;
    }

    /** Quests complete but not claimed yet, in book order. */
    List<Quest> ready() {
        return book.all().stream().filter(q -> states.containsKey(q.id()) && state(q) == State.READY).toList();
    }

    int totalComplete() {
        int sum = 0;
        for (int value : complete.values()) {
            sum += value;
        }
        return sum;
    }
}
