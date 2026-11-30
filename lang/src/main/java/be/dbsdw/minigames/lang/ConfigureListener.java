package be.dbsdw.minigames.lang;

import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent;
import java.util.concurrent.TimeUnit;
import org.bukkit.NamespacedKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

/**
 * Reads the {@code dbsdw:lang} cookie in the configuration phase, before the player joins, so the language the
 * other server left is known when the first items and messages are built.
 */
final class ConfigureListener implements Listener {
    private final LanguageService languages;
    private final NamespacedKey cookie;

    ConfigureListener(LanguageService languages, NamespacedKey cookie) {
        this.languages = languages;
        this.cookie = cookie;
    }

    @EventHandler
    public void onConfigure(AsyncPlayerConnectionConfigureEvent event) {
        PlayerConfigurationConnection connection = event.getConnection();
        if (!connection.isTransferred()) {
            return;
        }
        try {
            byte[] bytes = connection.retrieveCookie(cookie).get(2, TimeUnit.SECONDS);
            languages.applyCookie(connection.getProfile().getId(), bytes);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            // no cookie, or the client did not answer: detection on join still works
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
