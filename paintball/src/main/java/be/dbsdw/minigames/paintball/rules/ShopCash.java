package be.dbsdw.minigames.paintball.rules;

/**
 * What players earn with the shop on and in the bomb mode. Cash is per match and never saved.
 *
 * @param start       cash at the start (and, in the bomb mode, after the sides swap)
 * @param cap         nobody holds more than this
 * @param elimination per enemy knocked out
 * @param capture     per flag captured (capture the flag with shop)
 * @param flagReturn  per own flag brought back
 * @param roundWin    bomb mode: every player of the team that won the round
 * @param roundLoss   bomb mode: every player of the team that lost it, after one lost round
 * @param lossStep    bomb mode: added to the loss pay for every further lost round in a row
 * @param lossMax     bomb mode: the loss pay never goes above this
 * @param objective   bomb mode: planting or defusing the bomb
 */
public record ShopCash(int start, int cap, int elimination, int capture, int flagReturn, int roundWin, int roundLoss,
                       int lossStep, int lossMax, int objective) {
    public ShopCash {
        Settings.require(start >= 0 && elimination >= 0 && capture >= 0 && flagReturn >= 0 && roundWin >= 0
                && roundLoss >= 0 && lossStep >= 0 && lossMax >= 0 && objective >= 0, "shop.cash values must be >= 0");
        Settings.require(lossMax >= roundLoss, "shop.cash.loss-max must be >= shop.cash.round-loss");
        Settings.require(cap >= start, "shop.cash.max must be >= shop.cash.start");
    }

    public static ShopCash defaults() {
        return new ShopCash(800, 5000, 200, 600, 200, 1500, 900, 300, 1500, 300);
    }

    /** What a team gets for a lost round, given how many it has lost in a row (1 or more). */
    public int lossPay(int streak) {
        return Math.min(roundLoss + lossStep * (Math.max(streak, 1) - 1), lossMax);
    }
}
