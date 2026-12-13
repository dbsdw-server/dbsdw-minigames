package be.dbsdw.minigames.claims;

/** What may happen inside a claimed chunk. */
public final class ClaimRules {
    public enum Act { BREAK, PLACE, INTERACT, CONTAINER, ENTITY, BUCKET, FIRE, EXPLOSION }

    private ClaimRules() {}

    /**
     * @param chunkOwner the claim's owner, or null for wilderness (everything allowed)
     * @param actor the acting player's owner, or null for no player (explosions, mobs, fluids, fire spread)
     * @param enemyInCombat whether the actor's owner is fighting the claim's owner right now
     */
    public static boolean allowed(OwnerId chunkOwner, OwnerId actor, Act act, boolean enemyInCombat) {
        if (chunkOwner == null) {
            return true;
        }
        if (actor == null) {
            return false;
        }
        if (actor.equals(chunkOwner)) {
            return true;
        }
        if (!enemyInCombat) {
            return false;
        }
        // Explosions, fire and liquids outlive a fight and can't be traced to one fighter: never, even in combat.
        return switch (act) {
            case BREAK, PLACE, INTERACT, CONTAINER, ENTITY -> true;
            case BUCKET, FIRE, EXPLOSION -> false;
        };
    }
}
