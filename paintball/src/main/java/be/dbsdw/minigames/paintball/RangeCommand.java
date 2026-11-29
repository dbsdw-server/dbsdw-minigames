package be.dbsdw.minigames.paintball;

import be.dbsdw.minigames.core.api.MatchStarter;
import be.dbsdw.minigames.core.lobby.LobbyService;
import be.dbsdw.minigames.paintball.match.PracticeRange;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

/**
 * {@code /range}: from the lobby to the practice range, and from the range back to the lobby. Not
 * during a match of any game.
 */
final class RangeCommand implements BasicCommand {
    private final PaintballGame game;
    /** Null when the range is off in config. */
    private final PracticeRange range;
    private final LobbyService lobby;
    private final MatchStarter matches;

    RangeCommand(PaintballGame game, PracticeRange range, LobbyService lobby, MatchStarter matches) {
        this.game = game;
        this.range = range;
        this.lobby = lobby;
        this.matches = matches;
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        if (!(source.getSender() instanceof Player player)) {
            source.getSender().sendMessage(Component.text("Only players can use /range."));
            return;
        }
        if (range == null) {
            player.sendMessage(game.messages().get("practice.off"));
            return;
        }
        if (range.contains(player)) {
            lobby.send(player);
            player.sendMessage(game.messages().get("practice.left"));
            game.plugin().getLogger().info("[practice] " + player.getName() + " left the range");
            return;
        }
        if (game.players().containsKey(player.getUniqueId()) || matches.inMatch(player.getUniqueId())) {
            player.sendMessage(game.messages().get("practice.busy"));
            return;
        }
        if (!range.bring(player)) {
            player.sendMessage(game.messages().get("practice.off"));
            return;
        }
        player.sendMessage(game.messages().get("practice.joined"));
        game.plugin().getLogger().info("[practice] " + player.getName() + " went to the range");
    }
}
