package be.dbsdw.minigames.survivalcore;

import java.lang.reflect.Method;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;

/**
 * Pays money through the server's economy (Vault's {@code net.milkbowl.vault.economy.Economy}, provided by EssentialsC
 * via VaultUnlocked), silently: no console command, so no "An admin gave you" line. Reached by reflection, so the
 * plugins need no Vault jar to build. Runs on the global region scheduler.
 */
public final class Money {
    private static final String ECONOMY = "net.milkbowl.vault.economy.Economy";

    private Money() {}

    /** Deposits {@code amount} for the player; logs and does nothing when there is no economy. */
    public static void deposit(Plugin plugin, OfflinePlayer player, double amount) {
        if (amount <= 0) {
            return;
        }
        Bukkit.getGlobalRegionScheduler().execute(plugin, () -> {
            try {
                Class<?> type = economyClass();
                if (type == null) {
                    plugin.getLogger().severe("no Vault economy: " + player.getName() + " did not get " + amount);
                    return;
                }
                RegisteredServiceProvider<?> provider = Bukkit.getServicesManager().getRegistration(type);
                if (provider == null) {
                    plugin.getLogger().severe("no economy registered: " + player.getName() + " did not get " + amount);
                    return;
                }
                Object economy = provider.getProvider();
                Method deposit = type.getMethod("depositPlayer", OfflinePlayer.class, double.class);
                Object response = deposit.invoke(economy, player, amount);
                Method ok = response.getClass().getMethod("transactionSuccess");
                if (!Boolean.TRUE.equals(ok.invoke(response))) {
                    plugin.getLogger().severe("economy refused paying " + amount + " to " + player.getName());
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                plugin.getLogger().log(Level.SEVERE, "paying " + amount + " to " + player.getName() + " failed", e);
            }
        });
    }

    private static Class<?> economyClass() {
        for (Class<?> known : Bukkit.getServicesManager().getKnownServices()) {
            if (known.getName().equals(ECONOMY)) {
                return known;
            }
        }
        return null;
    }
}
