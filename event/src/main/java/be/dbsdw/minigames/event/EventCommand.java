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
 * {@code /event}: players open the queue dialog, and have {@code vote 1|2}, {@code tips}, {@code warmup},
 * {@code range} and {@code watch}. Staff ({@code minigames.admin}) also have {@code start [now|cancel]},
 * {@code stop confirm}, {@code status}, {@code list}, {@code add NAME}, {@code remove NAME}, {@code vote start|end},
 * {@code pick tdm|ctf|vote}, {@code warmup open|close|auto} and {@code delay MINUTES}. While the event is switched
 * off ({@code controller} is null) only {@code status} answers, and says so.
 */
final class EventCommand implements BasicCommand {
    private static final String ADMIN = "minigames.admin";
    private static final List<String> PLAYER_SUBS = List.of("vote", "tips", "warmup", "range", "watch");
    private static final List<String> SUBS = List.of("start", "stop", "status", "list", "add", "remove", "vote",
            "pick", "warmup", "delay", "tips", "range", "watch");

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
        if (args.length > 0 && controller != null && sender instanceof Player player && playerSub(player, args, staff)) {
            return;
        }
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
            case "start" -> start(sender, args);
            case "list" -> sender.sendMessage(controller.queueList(sender));
            case "vote" -> {
                String what = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                switch (what) {
                    case "start" -> tell(sender, controller.staffVoteStart() ? "command.vote-started" : "command.vote-failed");
                    case "end" -> tell(sender, controller.staffVoteEnd() ? "command.vote-ended" : "command.vote-none");
                    default -> tell(sender, "command.usage");
                }
            }
            case "pick" -> {
                String what = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                Integer option = switch (what) {
                    case "tdm", "maanwoud", "1" -> 0;
                    case "ctf", "kristaldiep", "2" -> 1;
                    default -> null;
                };
                if (option == null && !what.equals("vote")) {
                    tell(sender, "command.usage");
                } else if (controller.pick(option)) {
                    tell(sender, option == null ? "command.pick-vote" : "command.picked",
                            Placeholder.component("option", messages.get(sender, "vote.option-" + (option == null ? 1 : option + 1))));
                } else {
                    tell(sender, "command.pick-failed");
                }
            }
            case "warmup" -> {
                String what = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                switch (what) {
                    case "open" -> controller.warmupOverride(true);
                    case "close" -> controller.warmupOverride(false);
                    case "auto" -> controller.warmupOverride(null);
                    default -> {
                        tell(sender, "command.usage");
                        return;
                    }
                }
                tell(sender, "command.warmup", Placeholder.unparsed("setting", what),
                        Placeholder.unparsed("open", String.valueOf(controller.warmupOpenNow())));
            }
            case "delay" -> {
                try {
                    long minutes = Long.parseLong(args.length > 1 ? args[1] : "");
                    tell(sender, controller.delay(java.time.Duration.ofMinutes(minutes)) ? "command.delayed"
                            : "command.delay-failed", Placeholder.unparsed("minutes", String.valueOf(minutes)));
                } catch (NumberFormatException e) {
                    tell(sender, "command.usage");
                }
            }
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

    /** The subcommands every player has; false when {@code args} is none of them (or staff use another form). */
    private boolean playerSub(Player player, String[] args, boolean staff) {
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "vote" -> {
                if (args.length < 2 || (staff && (args[1].equalsIgnoreCase("start") || args[1].equalsIgnoreCase("end")))) {
                    return false;
                }
                switch (args[1]) {
                    case "1" -> controller.vote(player, 0);
                    case "2" -> controller.vote(player, 1);
                    default -> tell(player, "command.vote-usage");
                }
                return true;
            }
            case "tips" -> controller.tips(player);
            case "range" -> controller.range(player);
            case "watch" -> controller.watch(player);
            case "warmup" -> {
                if (staff && args.length > 1) {
                    return false;
                }
                controller.warmup(player);
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private void start(CommandSender sender, String[] args) {
        String what = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        if (what.equals("cancel")) {
            tell(sender, controller.cancelManualStart() ? "command.start-cancelled" : "command.start-none");
            return;
        }
        switch (controller.manualStart(what.equals("now"))) {
            case COUNTDOWN -> tell(sender, "command.start-countdown");
            case STARTED -> tell(sender, "command.started");
            case RUNNING -> tell(sender, "command.start-running");
            case IMPOSSIBLE -> tell(sender, "command.start-failed");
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
        boolean staff = source.getSender().hasPermission(ADMIN);
        if (args.length <= 1) {
            String typed = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            return (staff ? SUBS : PLAYER_SUBS).stream().filter(s -> s.startsWith(typed)).toList();
        }
        if (!staff) {
            return args.length == 2 && args[0].equalsIgnoreCase("vote") ? List.of("1", "2") : List.of();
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
        } else if (args.length == 2) {
            switch (sub) {
                case "start" -> names.addAll(List.of("now", "cancel"));
                case "vote" -> names.addAll(List.of("start", "end", "1", "2"));
                case "pick" -> names.addAll(List.of("tdm", "ctf", "vote"));
                case "warmup" -> names.addAll(List.of("open", "close", "auto"));
                case "delay" -> names.addAll(List.of("5", "10", "-5"));
                default -> { }
            }
        }
        return names.stream().filter(n -> n.toLowerCase(Locale.ROOT).startsWith(typed)).toList();
    }
}
