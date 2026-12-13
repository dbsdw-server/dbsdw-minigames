package me.frep.vulcan.api;

import me.frep.vulcan.api.data.IPlayerData;
import org.bukkit.entity.Player;

/** Stub of the methods DbsdwWatch calls; signatures as in Vulcan 2.9.7.29. */
public interface VulcanAPI {
    IPlayerData getPlayerData(Player player);

    int getPing(Player player);

    int getTransactionPing(Player player);

    double getKurtosis(Player player);

    double getCps(Player player);

    double getTps();

    int getTotalViolations(Player player);

    int getJoinTicks(Player player);

    /** Holder of the running API instance. */
    class Factory {
        private static VulcanAPI api;

        public static VulcanAPI getApi() {
            return api;
        }

        public static void setApi(VulcanAPI value) {
            api = value;
        }
    }
}
