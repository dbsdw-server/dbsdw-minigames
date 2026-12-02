package be.dbsdw.minigames.core.event;

import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

/**
 * The two gates the event plugin can hang on MinigameCore: one for going back to survival, one for joining a
 * public queue or room. A gate answers with the reason a player may not, or null; one that throws is logged and
 * counts as "may", so a broken event plugin never locks players in or out.
 */
public final class EventGates {
    private final Logger log;
    private volatile Function<Player, Component> travel;
    private volatile Function<Player, Component> play;

    public EventGates(Logger log) {
        this.log = log;
    }

    /** Replaces the travel gate; null removes it. */
    public void travelGate(Function<Player, Component> gate) {
        travel = gate;
    }

    /** Replaces the play gate; null removes it. */
    public void playGate(Function<Player, Component> gate) {
        play = gate;
    }

    /** Why the player may not go to survival now, or null. */
    public Component travelBlock(Player player) {
        return ask("travel", travel, player);
    }

    /** Why the player may not join a public queue or room now, or null. */
    public Component playBlock(Player player) {
        return ask("play", play, player);
    }

    private Component ask(String name, Function<Player, Component> gate, Player player) {
        if (gate == null) {
            return null;
        }
        try {
            return gate.apply(player);
        } catch (RuntimeException e) {
            log.log(Level.WARNING, "[event] the " + name + " gate failed; the player may", e);
            return null;
        }
    }
}
