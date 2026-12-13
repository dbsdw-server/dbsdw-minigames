package be.dbsdw.minigames.bridge.gate;

import be.dbsdw.minigames.lang.Lang;
import be.dbsdw.minigames.lang.LangMessages;
import fr.xephi.authme.events.LoginEvent;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.UUID;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * The gate's player events: refuses connections while CLOSED, starts the line after the AuthMe login, forgets
 * players on quit, and notes who is in a fight (a fighting player is not moved in the middle of it).
 */
final class GateListener implements Listener {
    private final EventGate gate;
    private final LangMessages messages;

    GateListener(EventGate gate, LangMessages messages) {
        this.gate = gate;
        this.messages = messages;
    }

    /**
     * While CLOSED, everyone but staff is refused as early as possible: LOWEST, before the ticket login (LOW) and
     * AuthMe's pre-join dialog (HIGHEST). Permissions are not known yet, so staff are ops and the config list.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onConfigure(AsyncPlayerConnectionConfigureEvent event) {
        if (gate.state() != GateState.CLOSED) {
            return;
        }
        PlayerConfigurationConnection connection = event.getConnection();
        UUID id = connection.getProfile().getId();
        String name = connection.getProfile().getName();
        if (id == null || name == null || gate.staffAtConnect(id, name)) {
            return;
        }
        InetSocketAddress address = connection.getClientAddress();
        Lang lang = messages.preLogin(id, address == null ? null : address.getAddress());
        connection.disconnect(messages.get(lang, "gate-closed", Placeholder.unparsed("time", gate.openingTime())));
    }

    @EventHandler
    public void onLogin(LoginEvent event) {
        gate.loggedIn(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        gate.left(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        Entity damager = event.getDamager();
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) {
            damager = shooter;
        }
        if (damager instanceof Player || damager instanceof Mob) {
            gate.damaged(victim.getUniqueId(), Instant.now());
        }
    }
}
