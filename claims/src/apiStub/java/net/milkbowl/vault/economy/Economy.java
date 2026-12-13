package net.milkbowl.vault.economy;

import org.bukkit.OfflinePlayer;

/** Stub of Vault's Economy (VaultUnlocked 2.20.3, javap): only what DbsdwClaims calls. Never packaged. */
public interface Economy {
    String format(double amount);

    double getBalance(OfflinePlayer player);

    boolean has(OfflinePlayer player, double amount);

    EconomyResponse withdrawPlayer(OfflinePlayer player, double amount);

    EconomyResponse depositPlayer(OfflinePlayer player, double amount);
}
