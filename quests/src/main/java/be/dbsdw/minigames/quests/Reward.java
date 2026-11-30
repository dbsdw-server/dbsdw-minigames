package be.dbsdw.minigames.quests;

import java.util.List;

/** What a quest gives when it is claimed: money, items, permanent perks (permissions) and extra console commands. */
record Reward(long money, List<Item> items, List<Perk> perks, List<String> commands) {
    record Item(String material, int amount) {}

    /** A permission granted for good, with the name players see (e.g. "/hat"). */
    record Perk(String permission, Text name) {}

    static final Reward NONE = new Reward(0, List.of(), List.of(), List.of());

    Reward {
        items = List.copyOf(items);
        perks = List.copyOf(perks);
        commands = List.copyOf(commands);
    }
}
