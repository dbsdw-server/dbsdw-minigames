package be.dbsdw.minigames.claims;

/** A team's (or teamless player's) claim status. */
public enum Status {
    /** Today's survival: may raid unclaimed bases and hit anyone; no protection. */
    UNCLAIMED,
    /** Protected chunks; may not raid or hit first. */
    CLAIMED,
    /** Unclaim requested: every Claimed rule still applies until the countdown ends. */
    UNCLAIMING;

    /** Whether the no-raid, no-first-hit rules apply. */
    public boolean bound() {
        return this != UNCLAIMED;
    }
}
