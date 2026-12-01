package be.dbsdw.minigames.collections;

import be.dbsdw.minigames.progress.StatSource;
import java.util.Locale;

/** How many of an entry a player has collected, from the statistics DbsdwProgress reads. */
final class Amounts {
    private Amounts() {}

    /** Items: picked up + crafted + smelted (our counter). Creatures: defeated. */
    static long amount(Entry entry, StatSource stats) {
        if (entry.kind() == Entry.Kind.CREATURE) {
            return stats.statistic("KILL_ENTITY", entry.subject());
        }
        return stats.statistic("PICKUP", entry.subject()) + stats.statistic("CRAFT_ITEM", entry.subject())
                + stats.counter("smelted/" + entry.subject().toLowerCase(Locale.ROOT));
    }
}
