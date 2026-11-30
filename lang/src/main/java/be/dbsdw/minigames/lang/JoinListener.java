package be.dbsdw.minigames.lang;

import java.net.InetAddress;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLocaleChangeEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** Detects a player's language on join and on a client language change, and picks up a choice carried by the transfer cookie. */
final class JoinListener implements Listener {
    private final LanguageService languages;
    private final ChoiceStore store;
    private final NamespacedKey cookie;

    JoinListener(LanguageService languages, ChoiceStore store, NamespacedKey cookie) {
        this.languages = languages;
        this.store = store;
        this.cookie = cookie;
    }

    private static InetAddress addressOf(Player player) {
        return player.getAddress() == null ? null : player.getAddress().getAddress();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        languages.detect(player.getUniqueId(), player.locale().toString(), addressOf(player));
        player.retrieveCookie(cookie).thenAccept(bytes -> {
            if (CookieCodec.isAuto(bytes)) {
                languages.clearChoice(player.getUniqueId(), player.locale().toString(), addressOf(player));
            } else {
                CookieCodec.decode(bytes).ifPresent(lang -> languages.choose(player.getUniqueId(), lang));
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLocale(PlayerLocaleChangeEvent event) {
        Player player = event.getPlayer();
        languages.detect(player.getUniqueId(), event.locale().toString(), addressOf(player));
    }

    /** Paper writes the client language onto the connection on every settings packet; put ours back. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onOptions(com.destroystokyo.paper.event.player.PlayerClientOptionsChangeEvent event) {
        languages.reapply(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        languages.forget(event.getPlayer().getUniqueId());
    }
}
