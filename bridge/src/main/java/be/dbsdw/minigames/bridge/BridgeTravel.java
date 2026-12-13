package be.dbsdw.minigames.bridge;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.travel.Destination;
import be.dbsdw.minigames.travel.Reachability;
import be.dbsdw.minigames.travel.TicketIssuer;
import be.dbsdw.minigames.travel.TravelConstants;
import com.viaversion.viaversion.api.Via;
import fr.xephi.authme.api.v3.AuthMeApi;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.geysermc.floodgate.api.FloodgateApi;

/** Sends a survival player to the minigame server with a signed ticket. Folia-safe. */
public final class BridgeTravel {
    static final NamespacedKey COOKIE = new NamespacedKey(TravelConstants.COOKIE_NAMESPACE, TravelConstants.COOKIE_PATH);
    static final NamespacedKey QUEUE_COOKIE =
            new NamespacedKey(TravelConstants.COOKIE_NAMESPACE, TravelConstants.QUEUE_COOKIE_PATH);

    private final Plugin plugin;
    private final TicketIssuer issuer;
    private final String host;
    private final int port;
    private final LangMessages messages;
    private final MinigamesLeave leave;

    /** {@code issuer} is null when the ticket secret is missing: travel is then refused. */
    BridgeTravel(Plugin plugin, TicketIssuer issuer, String host, int port, LangMessages messages, MinigamesLeave leave) {
        this.plugin = plugin;
        this.issuer = issuer;
        this.host = host;
        this.port = port;
        this.messages = messages;
        this.leave = leave;
    }

    /** How a send ended; see {@link #sendToMinigames(Player, String, Consumer, boolean)}. */
    public enum Outcome {
        /** The player was transferred (they disconnect in a moment). */
        STARTED,
        /** Refused: not logged in, Bedrock, an old client, or no ticket secret. Trying again will not help. */
        NOT_ELIGIBLE,
        /** The minigame server did not answer. Trying again later may help. */
        UNREACHABLE
    }

    public void sendToMinigames(Player player) {
        sendToMinigames(player, null);
    }

    /** Sends the player and, with a {@code queueKey}, has the minigame server put them in that public queue. */
    public void sendToMinigames(Player player, String queueKey) {
        sendToMinigames(player, queueKey, null, false);
    }

    /**
     * Like {@link #sendToMinigames(Player, String)}, and tells {@code done} how it ended, on the player's own thread
     * (the caller's thread for a refusal before the probe).
     *
     * @param done             may be null
     * @param quietUnreachable no message and no log line when the minigame server does not answer: for a line that
     *                         tries again every 20 seconds
     */
    public void sendToMinigames(Player player, String queueKey, Consumer<Outcome> done, boolean quietUnreachable) {
        if (issuer == null) {
            refuse(player, "unavailable", "ticket-secret not set");
            finish(done, Outcome.NOT_ELIGIBLE);
            return;
        }
        Eligibility eligibility = eligibility(player);
        switch (eligibility) {
            case NOT_LOGGED_IN -> refuse(player, "not-logged-in", eligibility.name());
            case BEDROCK -> refuse(player, "bedrock", eligibility.name());
            case WRONG_VERSION -> refuse(player, "wrong-version", eligibility.name());
            case OK -> {
                probeThenTransfer(player, queueKey, done, quietUnreachable);
                return;
            }
        }
        finish(done, Outcome.NOT_ELIGIBLE);
    }

    private static void finish(Consumer<Outcome> done, Outcome outcome) {
        if (done != null) {
            done.accept(outcome);
        }
    }

    /** Whether the player could travel now (logged in, Java, new enough); call on the player's thread. */
    public boolean eligible(Player player) {
        return issuer != null && eligibility(player) == Eligibility.OK;
    }

    private Eligibility eligibility(Player player) {
        UUID id = player.getUniqueId();
        boolean loggedIn = AuthMeApi.getInstance().isAuthenticated(player);
        boolean bedrock = Bukkit.getPluginManager().isPluginEnabled("floodgate") && FloodgateHook.isBedrock(id);
        boolean via = Bukkit.getPluginManager().isPluginEnabled("ViaVersion");
        int client = via ? ViaHook.clientProtocol(id) : 0;
        return Eligibility.check(loggedIn, bedrock, client);
    }

    private void probeThenTransfer(Player player, String queueKey, Consumer<Outcome> done, boolean quietUnreachable) {
        UUID id = player.getUniqueId();
        String name = player.getName();
        Bukkit.getAsyncScheduler().runNow(plugin, probe -> {
            boolean reachable = Reachability.isReachable(host, port, TravelConstants.PROBE_TIMEOUT);
            player.getScheduler().run(plugin, task -> {
                if (!reachable) {
                    if (!quietUnreachable) {
                        refuse(player, "unavailable", "minigame server " + host + ":" + port + " unreachable");
                    }
                    finish(done, Outcome.UNREACHABLE);
                    return;
                }
                player.sendMessage(messages.get("transferring"));
                player.storeCookie(COOKIE, issuer.issue(id, name, Destination.MINIGAMES));
                // Always set, so an old queue choice never carries over to a plain visit.
                player.storeCookie(QUEUE_COOKIE, queueKey == null ? new byte[0] : queueKey.getBytes(StandardCharsets.UTF_8));
                leave.mark(player);
                player.transfer(host, port);
                plugin.getLogger().info("[travel] " + name + " -> minigames" + (queueKey == null ? "" : " (queue " + queueKey + ")"));
                finish(done, Outcome.STARTED);
            }, null);
        });
    }

    private void refuse(Player player, String messageKey, String reason) {
        player.sendMessage(messages.get(messageKey));
        plugin.getLogger().info("[travel] " + player.getName() + " refused: " + reason);
    }

    /** Separate class so Floodgate's API is only loaded when the plugin is present. */
    private static final class FloodgateHook {
        static boolean isBedrock(UUID id) {
            return FloodgateApi.getInstance().isFloodgatePlayer(id);
        }
    }

    /** Separate class so ViaVersion's API is only loaded when the plugin is present. */
    private static final class ViaHook {
        static int clientProtocol(UUID id) {
            return Via.getAPI().getPlayerProtocolVersion(id).getVersion();
        }
    }
}
