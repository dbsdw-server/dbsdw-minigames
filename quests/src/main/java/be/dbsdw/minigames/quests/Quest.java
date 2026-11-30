package be.dbsdw.minigames.quests;

import be.dbsdw.minigames.progress.Rank;

import java.util.List;

/** A quest: a tier, a theme, an icon, texts, one or more goals and the reward. */
record Quest(String id, Rank tier, String theme, String icon, Text name, Text description, List<Goal> goals,
             Reward reward) {
    Quest {
        goals = List.copyOf(goals);
        if (goals.isEmpty()) {
            throw new IllegalArgumentException("quest " + id + " has no goals");
        }
    }

    Goal goal(String goalId) {
        for (Goal goal : goals) {
            if (goal.id().equals(goalId)) {
                return goal;
            }
        }
        return null;
    }
}
