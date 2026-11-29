package be.dbsdw.minigames.paintball.tutorial;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

/** {@code /tutorial}: a menu to see the Verfbom intro again or play the guided match against bots. */
public final class TutorialCommand implements BasicCommand {
    private final Tutorial tutorial;

    public TutorialCommand(Tutorial tutorial) {
        this.tutorial = tutorial;
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        if (source.getSender() instanceof Player player) {
            tutorial.menu(player);
        } else {
            source.getSender().sendMessage(Component.text("Only players can use /tutorial."));
        }
    }
}
