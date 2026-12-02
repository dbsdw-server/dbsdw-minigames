package be.dbsdw.minigames.core.travel;

import be.dbsdw.minigames.travel.PlayersRequest;
import be.dbsdw.minigames.travel.RemotePlayer;
import be.dbsdw.minigames.travel.TicketSigner;
import com.destroystokyo.paper.profile.ProfileProperty;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.metadata.MetadataValue;

/** Answers survival's signed question who is on this server, without bots and vanished players. */
public final class OnlinePlayers {
    private final TicketSigner signer;
    private final Clock clock;
    private final Set<String> hidden = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

    public OnlinePlayers(TicketSigner signer, Clock clock, List<String> hiddenNames) {
        this.signer = signer;
        this.clock = clock;
        hidden.addAll(hiddenNames);
    }

    /** The players for {@code query} (HTTP thread), or null when it is not signed. */
    public String text(String query) {
        if (!PlayersRequest.valid(signer, query, clock.instant())) {
            return null;
        }
        List<RemotePlayer> players = new ArrayList<>();
        for (Player player : List.copyOf(Bukkit.getOnlinePlayers())) {
            if (!hidden.contains(player.getName()) && !vanished(player)) {
                players.add(remote(player));
            }
        }
        return RemotePlayer.encode(players);
    }

    /** The flag vanish plugins share; Paper deprecated metadata, but they still use it. */
    @SuppressWarnings("deprecation")
    private static boolean vanished(Player player) {
        return player.getMetadata("vanished").stream().anyMatch(MetadataValue::asBoolean);
    }

    private static RemotePlayer remote(Player player) {
        for (ProfileProperty property : player.getPlayerProfile().getProperties()) {
            if (property.getName().equals("textures")) {
                String signature = property.getSignature();
                return new RemotePlayer(player.getUniqueId(), player.getName(), property.getValue(),
                        signature == null ? "" : signature);
            }
        }
        return new RemotePlayer(player.getUniqueId(), player.getName(), "", "");
    }
}
