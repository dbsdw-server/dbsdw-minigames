package be.dbsdw.minigames.progress;

import be.dbsdw.minigames.lang.LangMessages;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

/** DbsdwProgress: the survival progress tracker (ranks from statistics, live checks, profile menu). */
public final class ProgressPlugin extends JavaPlugin {
    private LangMessages messages;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        messages = LangMessages.load(this);
        ProgressService service = new ProgressService(this, rules(getConfig().getConfigurationSection("ranks")),
                getConfig().getLong("check-delay-ticks", 30));
        Counters counters = new Counters(this);
        service.counters(counters);
        getServer().getServicesManager().register(ProgressService.class, service, this, ServicePriority.Normal);
        getServer().getPluginManager().registerEvents(new CounterListener(this, counters, service,
                java.time.ZoneId.of(getConfig().getString("time-zone", "Europe/Brussels"))), this);
        getServer().getPluginManager().registerEvents(new ProgressTracker(this, service, messages,
                getConfig().getLong("check-minutes", 2) * 60 * 20), this);
        ProfileMenu profile = new ProfileMenu(service, messages);
        BasicCommand command = new BasicCommand() {
            @Override
            public void execute(CommandSourceStack source, String[] args) {
                if (source.getSender() instanceof Player player) {
                    profile.open(player);
                }
            }
        };
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register("profile", "Your survival rank and statistics", List.of("progress"), command));
        getLogger().info("DbsdwProgress " + getPluginMeta().getVersion() + " enabled");
    }

    private RankRules rules(ConfigurationSection section) {
        Map<Rank, RankRules.Need> needs = new EnumMap<>(Rank.class);
        if (section != null) {
            for (Rank rank : Rank.values()) {
                ConfigurationSection need = section.getConfigurationSection(rank.key());
                if (need != null) {
                    needs.put(rank, new RankRules.Need(need.getLong("play-hours"), need.getInt("advancements")));
                }
            }
        }
        return new RankRules(needs);
    }

    @Override
    public void onDisable() {
        if (messages != null) {
            messages.close();
        }
    }
}
