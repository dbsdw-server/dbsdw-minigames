package be.dbsdw.minigames.lang;

import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import java.util.Optional;
import java.util.function.Supplier;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/** Shows the server-list text in the language of the country the ping comes from (the client language is not known yet). */
final class MotdListener implements Listener {
    private final Supplier<FileConfiguration> config;
    private final Supplier<GeoCountry> geo;

    MotdListener(Supplier<FileConfiguration> config, Supplier<GeoCountry> geo) {
        this.config = config;
        this.geo = geo;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPing(PaperServerListPingEvent event) {
        FileConfiguration cfg = config.get();
        if (!cfg.getBoolean("motd.enabled", false)) {
            return;
        }
        Optional<String> country;
        try {
            country = geo.get().countryOf(event.getAddress());
        } catch (RuntimeException e) {
            country = Optional.empty();
        }
        event.motd(MotdChoice.motd(LanguageDetector.detect(Optional.empty(), "", country), cfg));
    }
}
