package be.dbsdw.minigames.bridge.gate;

import be.dbsdw.minigames.lang.LangMessages;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.command.CommandSender;

/**
 * {@code /eventgate closed|event|open|status} for {@code minigames.admin} and the console. {@code open} also runs
 * the config's {@code open-commands} once.
 */
final class EventGateCommand implements BasicCommand {
    private static final List<String> SUBS = List.of("closed", "event", "open", "status");

    private final EventGate gate;
    private final LangMessages messages;

    EventGateCommand(EventGate gate, LangMessages messages) {
        this.gate = gate;
        this.messages = messages;
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        if (!sender.hasPermission(EventGate.ADMIN)) {
            sender.sendMessage(messages.get(sender, "eventgate-no-permission"));
            return;
        }
        if (args.length != 1) {
            sender.sendMessage(messages.get(sender, "eventgate-usage"));
            return;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "status" -> sender.sendMessage(Component.text(gate.describe()));
            case "closed", "event", "open" -> {
                GateState to = GateState.valueOf(args[0].toUpperCase(Locale.ROOT));
                boolean changed = gate.force(to);
                sender.sendMessage(messages.get(sender, changed ? "eventgate-set" : "eventgate-same",
                        Placeholder.unparsed("state", to.name())));
            }
            default -> sender.sendMessage(messages.get(sender, "eventgate-usage"));
        }
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        if (!source.getSender().hasPermission(EventGate.ADMIN) || args.length > 1) {
            return List.of();
        }
        String typed = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        return SUBS.stream().filter(s -> s.startsWith(typed)).toList();
    }
}
