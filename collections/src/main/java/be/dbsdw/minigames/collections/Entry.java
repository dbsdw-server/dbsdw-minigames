package be.dbsdw.minigames.collections;

/**
 * One thing to collect: an item (picked up, crafted or smelted) or a creature (defeated). {@code levels} are the
 * amounts for level I, II, ...; {@code money} the reward per level.
 */
record Entry(String id, String category, Kind kind, String subject, long[] levels, long[] money) {
    enum Kind { ITEM, CREATURE }

    Entry {
        if (levels.length == 0 || levels.length != money.length) {
            throw new IllegalArgumentException(id + ": levels and money need the same, non-zero length");
        }
        for (int i = 1; i < levels.length; i++) {
            if (levels[i] <= levels[i - 1]) {
                throw new IllegalArgumentException(id + ": levels must go up");
            }
        }
        levels = levels.clone();
        money = money.clone();
    }

    /** The level an amount reaches (0 = not even level I). */
    int level(long amount) {
        int level = 0;
        while (level < levels.length && amount >= levels[level]) {
            level++;
        }
        return level;
    }

    int maxLevel() {
        return levels.length;
    }

    /** The amount for the next level, or the last one when every level is reached. */
    long next(int level) {
        return levels[Math.min(level, levels.length - 1)];
    }
}
