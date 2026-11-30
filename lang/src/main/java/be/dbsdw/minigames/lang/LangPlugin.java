package be.dbsdw.minigames.lang;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.YearMonth;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.bukkit.NamespacedKey;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

/** DbsdwLang: who speaks which language, on every DBSDW server. */
public final class LangPlugin extends JavaPlugin {
    private volatile GeoCountry geo = MmdbGeo.none();
    private MmdbGeo open;
    private LangMessages messages;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        Path dataDir = getDataFolder().toPath();
        ChoiceStore store = new ChoiceStore(dataDir.resolve("choices.properties"));
        LanguageService service = new LanguageService(store, () -> geo);
        getServer().getServicesManager().register(LanguageService.class, service, this, ServicePriority.Normal);
        LocaleOverride override = new LocaleOverride(getLogger());
        service.onChange((id, lang) -> {
            org.bukkit.entity.Player online = getServer().getPlayer(id);
            if (online != null) {
                override.apply(online, lang);
            }
        });
        messages = LangMessages.load(this, service);
        NamespacedKey cookie = new NamespacedKey("dbsdw", "lang");

        getServer().getPluginManager().registerEvents(new ConfigureListener(service, cookie), this);
        getServer().getPluginManager().registerEvents(new JoinListener(service, store, cookie), this);
        getServer().getPluginManager().registerEvents(new MotdListener(this::getConfig, () -> geo), this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register("language", "Choose English or Dutch", List.of("taal"),
                        new LangCommand(service, messages, cookie)));
        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new PapiExpansion(this, service, messages).register();
        }

        Path database = dataDir.resolve(getConfig().getString("geo.database", "dbip-country-lite.mmdb"));
        reopenGeo(database);
        if (getConfig().getBoolean("geo.refresh", true)) {
            GeoUpdater updater = new GeoUpdater(database, GeoUpdater.dbIpSources(YearMonth.now()), getLogger());
            getServer().getAsyncScheduler().runAtFixedRate(this, task -> {
                if (updater.refreshIfStale(Duration.ofDays(28))) {
                    reopenGeo(database);
                }
            }, 1, 24 * 60, TimeUnit.MINUTES);
        }
    }

    private synchronized void reopenGeo(Path database) {
        MmdbGeo next = null;
        if (database.toFile().exists()) {
            try {
                next = MmdbGeo.open(database);
            } catch (IOException e) {
                getLogger().warning("Cannot read the geo database " + database.getFileName() + ": " + e.getMessage());
            }
        }
        MmdbGeo previous = open;
        open = next;
        geo = next != null ? next : MmdbGeo.none();
        if (previous != null) {
            try {
                previous.close();
            } catch (IOException ignored) {
                // the old file handle is released when the mapping is collected
            }
        }
    }

    @Override
    public synchronized void onDisable() {
        getServer().getServicesManager().unregisterAll(this);
        if (messages != null) {
            messages.close();
        }
        geo = MmdbGeo.none();
        if (open != null) {
            try {
                open.close();
            } catch (IOException ignored) {
                // shutting down
            }
        }
    }
}
