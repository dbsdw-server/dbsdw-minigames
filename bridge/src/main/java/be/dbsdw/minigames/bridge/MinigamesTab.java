package be.dbsdw.minigames.bridge;

import be.dbsdw.minigames.travel.PlayersRequest;
import be.dbsdw.minigames.travel.RemotePlayer;
import be.dbsdw.minigames.travel.RemoteRoster;
import be.dbsdw.minigames.travel.TicketSigner;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.player.TextureProperty;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate.Action;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate.PlayerInfo;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

/**
 * Shows the players on the minigame server in this server's TAB list, below the players here. Reads them
 * from the minigame server now and then and sends player-info packets; see {@link RemoteRoster} for who is
 * shown. The roster and the packets that follow from it are handled under one lock, so every client gets
 * them in order. Folia-safe: packets are sent from any thread.
 */
final class MinigamesTab implements Listener {
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    /** Covers the time between the login and the join, e.g. a resource pack download. */
    private static final Duration LOGIN_HOLD = Duration.ofSeconds(60);
    /** Lets the server's own removal of a leaving player go first. */
    private static final Duration QUIT_HOLD = Duration.ofSeconds(3);
    private static final int FAILURES_BEFORE_CLEAR = 3;
    /** The client sorts the highest order first; players here have 0. */
    private static final int BELOW_EVERYONE = -1;

    private final Plugin plugin;
    private final TicketSigner signer;
    private final Clock clock;
    private final URI players;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final RemoteRoster roster = new RemoteRoster();
    private int failures;

    private MinigamesTab(Plugin plugin, TicketSigner signer, Clock clock, URI players) {
        this.plugin = plugin;
        this.signer = signer;
        this.clock = clock;
        this.players = players;
    }

    /** Starts polling /players next to {@code statusUrl}, unless that is empty or invalid (then logs why). */
    static void start(Plugin plugin, TicketSigner signer, Clock clock, String statusUrl, int pollSeconds) {
        URI uri;
        try {
            uri = URI.create(statusUrl == null ? "" : statusUrl.trim());
            if (!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme())) {
                throw new IllegalArgumentException("not http(s)");
            }
        } catch (IllegalArgumentException e) {
            plugin.getLogger().info("[tab-list] no usable queue-notify.status-url - minigame players are not shown");
            return;
        }
        MinigamesTab tab = new MinigamesTab(plugin, signer, clock, uri.resolve("players"));
        Bukkit.getPluginManager().registerEvents(tab, plugin);
        long every = Math.max(2, pollSeconds);
        Bukkit.getAsyncScheduler().runAtFixedRate(plugin, task -> tab.poll(), every, every, TimeUnit.SECONDS);
        plugin.getLogger().info("[tab-list] reading " + tab.players + " every " + every + "s");
    }

    private void poll() {
        List<RemotePlayer> remote;
        try {
            remote = RemotePlayer.decode(fetch());
            if (failures >= FAILURES_BEFORE_CLEAR) {
                plugin.getLogger().info("[tab-list] players readable again");
            }
            failures = 0;
        } catch (IOException e) {
            if (++failures != FAILURES_BEFORE_CLEAR) {
                return;
            }
            plugin.getLogger().info("[tab-list] cannot read " + players + ": " + e);
            remote = List.of();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        synchronized (roster) {
            Set<UUID> local = Bukkit.getOnlinePlayers().stream().map(Player::getUniqueId).collect(Collectors.toSet());
            RemoteRoster.Change change = roster.update(remote, local, clock.instant());
            if (!change.removed().isEmpty()) {
                broadcastRemoval(change.removed());
            }
            if (!change.added().isEmpty()) {
                Bukkit.getOnlinePlayers().forEach(viewer -> send(viewer, entries(change.added())));
            }
        }
    }

    private String fetch() throws IOException, InterruptedException {
        URI uri = URI.create(players + "?" + PlayersRequest.query(signer, clock.instant()));
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(uri).timeout(TIMEOUT).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("HTTP " + response.statusCode());
        }
        return response.body();
    }

    /** Someone comes here: their minigames entry goes before the server sends their own. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() == AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            hold(event.getUniqueId(), LOGIN_HOLD);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        hold(player.getUniqueId(), QUIT_HOLD);
        // A moment later the client is ready for it, and the TAB plugin has set up its list.
        player.getScheduler().runDelayed(plugin, task -> {
            synchronized (roster) {
                List<RemotePlayer> shown = roster.shown();
                if (!shown.isEmpty()) {
                    send(player, entries(shown));
                }
            }
        }, null, 20);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        hold(event.getPlayer().getUniqueId(), QUIT_HOLD);
    }

    private void hold(UUID id, Duration time) {
        synchronized (roster) {
            if (roster.hold(id, clock.instant().plus(time))) {
                broadcastRemoval(List.of(id));
            }
        }
    }

    private static void broadcastRemoval(List<UUID> ids) {
        Bukkit.getOnlinePlayers().forEach(viewer -> send(viewer, new WrapperPlayServerPlayerInfoRemove(ids)));
    }

    /** A wrapper is written once, so every viewer gets a new one. */
    private static void send(Player viewer, PacketWrapper<?> packet) {
        PacketEvents.getAPI().getPlayerManager().sendPacket(viewer, packet);
    }

    private static WrapperPlayServerPlayerInfoUpdate entries(List<RemotePlayer> remote) {
        return new WrapperPlayServerPlayerInfoUpdate(EnumSet.of(Action.ADD_PLAYER, Action.UPDATE_GAME_MODE,
                Action.UPDATE_LISTED, Action.UPDATE_LATENCY, Action.UPDATE_DISPLAY_NAME, Action.UPDATE_LIST_ORDER),
                remote.stream().map(MinigamesTab::entry).toList());
    }

    /** Spectator: the client then leaves out the TAB plugin's health number, which would be 0. */
    private static PlayerInfo entry(RemotePlayer player) {
        List<TextureProperty> skin = player.skin().isEmpty() ? List.of() : List.of(new TextureProperty("textures",
                player.skin(), player.skinSignature().isEmpty() ? null : player.skinSignature()));
        Component name = Component.text(player.name(), NamedTextColor.GRAY)
                .append(Component.text(" [Minigames]", NamedTextColor.AQUA));
        return new PlayerInfo(new UserProfile(player.id(), player.name(), skin), true, 0, GameMode.SPECTATOR, name,
                null, BELOW_EVERYONE);
    }
}
