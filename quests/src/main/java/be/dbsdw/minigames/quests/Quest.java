package be.dbsdw.minigames.quests;

import be.dbsdw.minigames.progress.Rank;
import java.util.List;

/**
 * A quest: a tier, a theme, an icon, texts, one or more goals and the reward. Story quests are done once; daily and
 * weekly quests are handed out per period from their pool.
 */
record Quest(String id, Rank tier, String theme, String icon, Text name, Text description, List<Goal> goals,
             Reward reward, Pool pool) {
    enum Pool { STORY, DAILY, WEEKLY }

    Quest {
        goals = List.copyOf(goals);
        if (goals.isEmpty()) {
            throw new IllegalArgumentException("quest " + id + " has no goals");
        }
        if (pool != Pool.STORY && goals.stream().anyMatch(g -> !g.counts() && g.kind() != Goal.Kind.DELIVER)) {
            throw new IllegalArgumentException("quest " + id + ": daily and weekly quests take only stat, counter and deliver goals");
        }
    }

    Quest(String id, Rank tier, String theme, String icon, Text name, Text description, List<Goal> goals, Reward reward) {
        this(id, tier, theme, icon, name, description, goals, reward, Pool.STORY);
    }

    Goal goal(String goalId) {
        for (Goal goal : goals) {
            if (goal.id().equals(goalId)) {
                return goal;
            }
        }
        return null;
    }

    boolean periodic() {
        return pool != Pool.STORY;
    }
}
