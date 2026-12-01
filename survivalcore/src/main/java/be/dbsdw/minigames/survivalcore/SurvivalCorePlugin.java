package be.dbsdw.minigames.survivalcore;

import be.dbsdw.minigames.lang.LangMessages;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

/** DbsdwSurvival: the optional survival resource pack and the shared menu look for the survival plugins. */
public final class SurvivalCorePlugin extends JavaPlugin {
    private LangMessages messages;
    private SurvivalPack pack;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        messages = LangMessages.load(this);
        SurvivalUi ui = new SurvivalUi();
        getServer().getServicesManager().register(SurvivalUi.class, ui, this, ServicePriority.Normal);
        getServer().getPluginManager().registerEvents(new MenuListener(), this);
        if (getConfig().getBoolean("pack.enabled", true)) {
            pack = SurvivalPack.start(getDataFolder().toPath().resolve(getConfig().getString("pack.file", "survival-pack.zip")),
                    getConfig().getString("pack.bind", "0.0.0.0"), getConfig().getInt("pack.port", 25602),
                    getConfig().getString("pack.public-url", ""), messages, ui, getLogger());
            if (pack != null) {
                getServer().getPluginManager().registerEvents(pack, this);
            }
        }
        getLogger().info("DbsdwSurvival " + getPluginMeta().getVersion() + " enabled");
    }

    @Override
    public void onDisable() {
        if (pack != null) {
            pack.stop();
        }
        if (messages != null) {
            messages.close();
        }
    }
}
