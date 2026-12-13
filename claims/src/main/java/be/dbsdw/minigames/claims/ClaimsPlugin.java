package be.dbsdw.minigames.claims;

import org.bukkit.plugin.java.JavaPlugin;

/** DbsdwClaims: protected chunks for teams that give up raiding and first hits. */
public final class ClaimsPlugin extends JavaPlugin {
    @Override
    public void onEnable() {
        saveDefaultConfig();
    }
}
