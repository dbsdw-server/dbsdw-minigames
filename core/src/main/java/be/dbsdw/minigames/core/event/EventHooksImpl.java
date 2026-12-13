package be.dbsdw.minigames.core.event;

import be.dbsdw.minigames.core.api.EventHooks;
import be.dbsdw.minigames.core.api.MatchEnd;
import be.dbsdw.minigames.core.api.MatchStarter;
import be.dbsdw.minigames.core.api.ModeSpec;
import be.dbsdw.minigames.core.match.MatchManager;
import be.dbsdw.minigames.core.pack.PackHost;
import be.dbsdw.minigames.core.stats.StatsStore;
import be.dbsdw.minigames.core.travel.CoreTravel;
import be.dbsdw.minigames.travel.PayoutSignature;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

/** {@link EventHooks} on top of the match manager, the stats database, the pack host and travel; each may be absent. */
public final class EventHooksImpl implements EventHooks {
    private static final String GAME = "paintball";

    private final EventGates gates;
    private final MatchManager matches;
    private final StatsStore stats;
    private final PackHost pack;
    private final PayoutSignature signature;
    private final CoreTravel travel;
    private final Logger log;

    /** {@code stats}, {@code pack}, {@code signature} and {@code travel} are null when the server has none. */
    public EventHooksImpl(EventGates gates, MatchManager matches, StatsStore stats, PackHost pack,
                          PayoutSignature signature, CoreTravel travel, Logger log) {
        this.gates = gates;
        this.matches = matches;
        this.stats = stats;
        this.pack = pack;
        this.signature = signature;
        this.travel = travel;
        this.log = log;
    }

    @Override
    public void travelGate(Function<Player, Component> gate) {
        gates.travelGate(gate);
    }

    @Override
    public void playGate(Function<Player, Component> gate) {
        gates.playGate(gate);
    }

    @Override
    public MatchStarter.Result start(ModeSpec mode, List<List<UUID>> teams, MatchEnd end) {
        return matches.start(mode, teams, end);
    }

    @Override
    public List<List<UUID>> balancedTeams(String gameId, List<UUID> players) {
        return matches.publicPlay().teams(gameId, players);
    }

    @Override
    public CompletableFuture<Void> pay(UUID player, String name, long amount) {
        if (stats == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("no stats database"));
        }
        if (amount <= 0) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("amount must be above 0: " + amount));
        }
        return stats.recordPayout(player, name, GAME, amount, StatsStore.EVENT_OPPONENTS, System.currentTimeMillis());
    }

    @Override
    public boolean serveSigned(String path, String method, Function<String, String> handler) {
        if (pack == null || signature == null) {
            return false;
        }
        pack.serveSigned(path, method, signature, handler);
        return true;
    }

    @Override
    public void sendToSurvival(Player player) {
        if (travel == null) {
            log.warning("[event] cannot send " + player.getName() + " to survival: travel is not configured");
            return;
        }
        travel.sendToSurvival(player);
    }
}
