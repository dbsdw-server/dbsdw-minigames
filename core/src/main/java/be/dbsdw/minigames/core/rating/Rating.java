package be.dbsdw.minigames.core.rating;

/**
 * A player's hidden skill rating in one game, and how many rated matches it is based on. Never shown
 * to players; it only balances public queue teams.
 */
public record Rating(double value, int matches) {
    public static final Rating START = new Rating(1000, 0);
}
