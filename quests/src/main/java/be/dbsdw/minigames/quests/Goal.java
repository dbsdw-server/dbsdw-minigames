package be.dbsdw.minigames.quests;

import java.util.List;

/**
 * One goal of a quest.
 *
 * <ul>
 *   <li>{@link Kind#STAT}: a vanilla statistic ({@code stat}), summed over {@code subjects} (materials or entity
 *       types; empty for untyped statistics), divided by {@code per} (e.g. 72000 ticks = 1 hour).</li>
 *   <li>{@link Kind#COUNTER}: one of DbsdwProgress's own counters, summed over {@code subjects}, divided by {@code per}.</li>
 *   <li>{@link Kind#ADVANCEMENT}: the advancement {@code subjects.get(0)} is done; amount 1.</li>
 *   <li>{@link Kind#DELIVER}: hand in {@code amount} of the material {@code subjects.get(0)}.</li>
 *   <li>{@link Kind#LEVEL}: reach XP level {@code amount}.</li>
 *   <li>{@link Kind#WEAR}: wear {@code amount} armour pieces made of {@code subjects}, each with {@code enchant} at
 *       {@code enchantLevel} or more when an enchantment is given.</li>
 *   <li>{@link Kind#ENCHANT}: carry or wear an item (or book) with {@code enchant} at level {@code amount}.</li>
 * </ul>
 */
record Goal(String id, Kind kind, String stat, List<String> subjects, long amount, long per, Text text,
            String enchant, int enchantLevel) {
    enum Kind { STAT, COUNTER, ADVANCEMENT, DELIVER, LEVEL, WEAR, ENCHANT }

    Goal {
        subjects = List.copyOf(subjects);
        if (amount < 1) {
            throw new IllegalArgumentException("goal " + id + ": amount must be at least 1");
        }
        if (per < 1) {
            throw new IllegalArgumentException("goal " + id + ": per must be at least 1");
        }
        boolean ok = switch (kind) {
            case STAT -> true;
            case COUNTER, WEAR -> !subjects.isEmpty();
            case ADVANCEMENT, DELIVER -> subjects.size() == 1;
            case LEVEL -> subjects.isEmpty();
            case ENCHANT -> subjects.isEmpty() && enchant != null;
        };
        if (!ok) {
            throw new IllegalArgumentException("goal " + id + ": wrong subjects for a " + kind.name().toLowerCase() + " goal");
        }
    }

    Goal(String id, Kind kind, String stat, List<String> subjects, long amount, long per, Text text) {
        this(id, kind, stat, subjects, amount, per, text, null, 0);
    }

    /** The first subject (the material shown as icon, the advancement, the delivered material), or null. */
    String subject() {
        return subjects.isEmpty() ? null : subjects.get(0);
    }

    /** Goals whose value only goes up over time; daily and weekly quests count them from when they were given. */
    boolean counts() {
        return kind == Kind.STAT || kind == Kind.COUNTER;
    }
}
