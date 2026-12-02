package be.dbsdw.minigames.core.api;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

/**
 * What MinigameCore offers the event plugin. Get it with
 * {@code getServer().getServicesManager().load(EventHooks.class)}.
 */
public interface EventHooks {
    /**
     * Why the player may not go to survival now, or null. One gate at a time; null removes it. Asked on the
     * player's own thread at the start of {@code /survival} and the lobby bed, not when the server shuts down.
     * A gate that throws is logged and counts as "may".
     */
    void travelGate(Function<Player, Component> gate);

    /**
     * Why the player may not join a public queue or room now, or null. Asked on the player's thread before
     * joining or making a queue or room, never when leaving one. A gate that throws counts as "may".
     */
    void playGate(Function<Player, Component> gate);

    /**
     * Like {@link MatchStarter#start}; {@code end} is called once, on the main thread, however the match ends
     * (see {@link MatchEnd}). It is never called when the result is not {@code STARTED}. The match has no public
     * play: no rating change and no normal reward; XP counts as usual.
     */
    MatchStarter.Result start(ModeSpec mode, List<List<UUID>> teams, MatchEnd end);

    /**
     * Two teams as even as possible by hidden rating, the first one the bigger when the number is odd; ratings are
     * only read. Needs at least 2 players.
     */
    List<List<UUID>> balancedTeams(String gameId, List<UUID> players);

    /**
     * Survival money outside the daily cap and the same-opponents rule, handed to survival like any payout. The
     * future fails (it is not thrown) when there is no stats database or the amount is not above 0.
     */
    CompletableFuture<Void> pay(UUID player, String name, long amount);

    /**
     * {@code PackHost#serveSigned} with the ticket secret; false when there is no pack host or secret. The
     * handler runs on an HTTP thread, not the main thread, and gets the request body.
     *
     * @throws IllegalArgumentException when the path is already served
     */
    boolean serveSigned(String path, String method, Function<String, String> handler);

    /** The same as {@code /survival}, so the travel gate applies. Does nothing when travel is not configured. */
    void sendToSurvival(Player player);
}
