package be.dbsdw.minigames.pulse;

import java.util.LinkedHashMap;
import java.util.Map;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;

/** Minecraft's own statistics read at join and quit; the difference is what the player did this session. */
final class Stats {
    private static final Map<String, Statistic> READ = new LinkedHashMap<>();

    static {
        READ.put("walk_cm", Statistic.WALK_ONE_CM);
        READ.put("sprint_cm", Statistic.SPRINT_ONE_CM);
        READ.put("swim_cm", Statistic.SWIM_ONE_CM);
        READ.put("fly_cm", Statistic.AVIATE_ONE_CM);
        READ.put("boat_cm", Statistic.BOAT_ONE_CM);
        READ.put("horse_cm", Statistic.HORSE_ONE_CM);
        READ.put("jumps", Statistic.JUMP);
        READ.put("mob_kills", Statistic.MOB_KILLS);
        READ.put("player_kills", Statistic.PLAYER_KILLS);
        READ.put("deaths", Statistic.DEATHS);
        READ.put("damage_dealt", Statistic.DAMAGE_DEALT);
        READ.put("damage_taken", Statistic.DAMAGE_TAKEN);
        READ.put("fish", Statistic.FISH_CAUGHT);
        READ.put("villager_trades", Statistic.TRADED_WITH_VILLAGER);
        READ.put("animals_bred", Statistic.ANIMALS_BRED);
        READ.put("chests_opened", Statistic.CHEST_OPENED);
    }

    private Stats() {}

    /** Must run on the player's own (region) thread. */
    static Map<String, Long> read(Player player) {
        Map<String, Long> out = new LinkedHashMap<>();
        READ.forEach((key, stat) -> out.put(key, (long) player.getStatistic(stat)));
        return out;
    }
}
