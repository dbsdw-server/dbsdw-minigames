package be.dbsdw.minigames.core.travel;

import be.dbsdw.minigames.core.event.EventGates;
import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.travel.Destination;
import be.dbsdw.minigames.travel.Reachability;
import be.dbsdw.minigames.travel.TicketIssuer;
import be.dbsdw.minigames.travel.TravelConstants;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Sends players back to survival with a signed ticket. */
public final class CoreTravel {
    static final NamespacedKey COOKIE = new NamespacedKey(TravelConstants.COOKIE_NAMESPACE, TravelConstants.COOKIE_PATH);

    private final Plugin plugin;
    private final TicketIssuer issuer;
    private final String host;
    private final int port;
    private final LangMessages messages;
    private final EventGates gates;

    public CoreTravel(Plugin plugin, TicketIssuer issuer, String host, int port, LangMessages messages,
                      EventGates gates) {
        this.plugin = plugin;
        this.issuer = issuer;
        this.host = host;
        this.port = port;
        this.messages = messages;
        this.gates = gates;
    }

    /** The voluntary way back; an event gate may refuse it (the shutdown path never asks). */
    public void sendToSurvival(Player player) {
        Component blocked = gates.travelBlock(player);
        if (blocked != null) {
            player.sendMessage(blocked);
            return;
        }
        UUID id = player.getUniqueId();
        String name = player.getName();
        Bukkit.getAsyncScheduler().runNow(plugin, probe -> {
            boolean reachable = Reachability.isReachable(host, port, TravelConstants.PROBE_TIMEOUT);
            player.getScheduler().run(plugin, task -> {
                if (!reachable) {
                    player.sendMessage(messages.get(player, "survival-unavailable"));
                    plugin.getLogger().info("[travel] " + name + " refused: survival " + host + ":" + port + " unreachable");
                    return;
                }
                player.sendMessage(messages.get(player, "to-survival"));
                transfer(player, id, name);
            }, null);
        });
    }

    /** On shutdown: everyone online goes to survival instead of being kicked. No probe; the server is going down. */
    public void sendAllToSurvivalForShutdown() {
        List<? extends Player> online = List.copyOf(Bukkit.getOnlinePlayers());
        for (Player player : online) {
            player.sendMessage(messages.get(player, "shutdown"));
            transfer(player, player.getUniqueId(), player.getName());
        }
        if (!online.isEmpty()) {
            plugin.getLogger().info("[travel] shutdown: sent " + online.size() + " player(s) to survival");
        }
    }

    private void transfer(Player player, UUID id, String name) {
        player.storeCookie(COOKIE, issuer.issue(id, name, Destination.SURVIVAL));
        player.transfer(host, port);
        plugin.getLogger().info("[travel] " + name + " -> survival");
    }
}
