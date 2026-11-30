package be.dbsdw.minigames.quests;

import java.util.List;

/**
 * One goal of a quest.
 *
 * <ul>
 *   <li>{@link Kind#STAT}: a vanilla statistic ({@code stat}), summed over {@code subjects} (materials or entity
 *       types; empty for untyped statistics), divided by {@code per} (e.g. 72000 ticks = 1 hour).</li>
 *   <li>{@link Kind#ADVANCEMENT}: the advancement {@code subjects.get(0)} is done; amount 1.</li>
 *   <li>{@link Kind#DELIVER}: hand in {@code amount} of the material {@code subjects.get(0)}.</li>
 * </ul>
 */
record Goal(String id, Kind kind, String stat, List<String> subjects, long amount, long per, Text text) {
    enum Kind { STAT, ADVANCEMENT, DELIVER }

    Goal {
        subjects = List.copyOf(subjects);
        if (amount < 1) {
            throw new IllegalArgumentException("goal " + id + ": amount must be at least 1");
        }
        if (per < 1) {
            throw new IllegalArgumentException("goal " + id + ": per must be at least 1");
        }
        if (kind != Kind.STAT && subjects.size() != 1) {
            throw new IllegalArgumentException("goal " + id + ": needs exactly one " + kind.name().toLowerCase());
        }
    }

    /** The first subject (the material shown as icon, the advancement, the delivered material), or null. */
    String subject() {
        return subjects.isEmpty() ? null : subjects.get(0);
    }

    Goal withSubjects(List<String> expanded) {
        return new Goal(id, kind, stat, expanded, amount, per, text);
    }
}
