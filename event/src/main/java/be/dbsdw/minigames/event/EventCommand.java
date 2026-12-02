package be.dbsdw.minigames.event;

import be.dbsdw.minigames.lang.LangMessages;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /event}: players open the queue dialog. Staff ({@code minigames.admin}) also have {@code start},
 * {@code stop confirm}, {@code status}, {@code add NAME} and {@code remove NAME}. While the event is switched off
 * ({@code controller} is null) only {@code status} answers, and says so.
 */
final class EventCommand implements BasicCommand {
    private static final String ADMIN = "minigames.admin";
    private static final List<String> SUBS = List.of("start", "stop", "status", "add", "remove");

    private final LangMessages messages;
    private final EventController controller;

    EventCommand(LangMessages messages, EventController controller) {
        this.messages = messages;
        this.controller = controller;
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        boolean staff = sender.hasPermission(ADMIN);
        if (args.length == 0 || !staff) {
            if (!(sender instanceof Player player)) {
                tell(sender, "command.usage");
            } else if (controller == null) {
                tell(sender, "command.disabled-player");
            } else {
                controller.open(player);
            }
            return;
        }
        if (controller == null) {
            tell(sender, "command.disabled");
            return;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "status" -> sender.sendMessage(controller.statusFor(sender));
            case "start" -> tell(sender, controller.forceStart() ? "command.started" : "command.start-failed");
            case "stop" -> {
                if (args.length > 1 && args[1].equalsIgnoreCase("confirm")) {
                    tell(sender, controller.stop() ? "command.stopped" : "command.stop-failed");
                } else {
                    tell(sender, "command.stop-confirm");
                }
            }
            case "add" -> add(sender, args);
            case "remove" -> {
                if (args.length < 2) {
                    tell(sender, "command.usage");
                } else {
                    String name = args[1];
                    tell(sender, controller.remove(name) ? "command.removed" : "command.not-queued",
                            Placeholder.unparsed("player", name));
                }
            }
            default -> tell(sender, "command.usage");
        }
    }

    private void add(CommandSender sender, String[] args) {
        if (args.length < 2) {
            tell(sender, "command.usage");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            tell(sender, "command.not-online", Placeholder.unparsed("player", args[1]));
            return;
        }
        OptionalInt place = controller.add(target);
        if (place.isPresent()) {
            tell(sender, "command.added", Placeholder.unparsed("player", target.getName()),
                    Placeholder.unparsed("place", String.valueOf(place.getAsInt())));
        } else {
            tell(sender, "command.add-failed", Placeholder.unparsed("player", target.getName()));
        }
    }

    private void tell(CommandSender sender, String key, TagResolver... resolvers) {
        sender.sendMessage(messages.get(sender, key, resolvers));
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        if (!source.getSender().hasPermission(ADMIN)) {
            return List.of();
        }
        if (args.length <= 1) {
            String typed = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            return SUBS.stream().filter(s -> s.startsWith(typed)).toList();
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        String typed = args[1].toLowerCase(Locale.ROOT);
        List<String> names = new ArrayList<>();
        if (args.length == 2 && sub.equals("add")) {
            Bukkit.getOnlinePlayers().forEach(p -> names.add(p.getName()));
        } else if (args.length == 2 && sub.equals("remove") && controller != null) {
            names.addAll(controller.queuedNames());
        } else if (args.length == 2 && sub.equals("stop")) {
            names.add("confirm");
        }
        return names.stream().filter(n -> n.toLowerCase(Locale.ROOT).startsWith(typed)).toList();
    }
}
