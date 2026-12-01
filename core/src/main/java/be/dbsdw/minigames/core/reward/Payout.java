package be.dbsdw.minigames.core.reward;

import java.util.UUID;

/** Survival money owed to a player for a public match, not yet confirmed as paid by survival. */
public record Payout(long id, UUID player, String name, String game, long amount) {
}
