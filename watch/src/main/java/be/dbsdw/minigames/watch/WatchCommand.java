package be.dbsdw.minigames.watch;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /watch [status [player] | level <player> <rest|normal|alert|close> | reload | site ...]}, staff only.
 * {@code /watch site add <name> [viewer|staff|admin]}, {@code site reset <name>}, {@code site role <name> <role>},
 * {@code site remove <name>} and {@code site list} manage the accounts of cheats.dbsdw.com.
 */
final class WatchCommand implements BasicCommand {
    private static final String PERMISSION = "dbsdw.watch.admin";
    private final WatchPlugin plugin;

    WatchCommand(WatchPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String permission() {
        return PERMISSION;
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        WatchService service = plugin.service();
        String sub = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "status" -> {
                if (args.length >= 2) {
                    PlayerWatch watch = find(service, args[1]);
                    sender.sendMessage(watch == null ? args[1] + " is not being watched." : line(watch));
                    return;
                }
                WatchService.Settings s = service.settings();
                sender.sendMessage("DbsdwWatch: decider " + s.decider().describe()
                        + (service.deciderDown() ? " (unreachable, queueing)" : "")
                        + (s.shadow() ? ", shadow mode" : ", live") + ".");
                FlagStream flags = plugin.flags();
                sender.sendMessage("Flag archive: " + flags.sent() + " flags sent, " + flags.waiting() + " waiting"
                        + (flags.down() ? ", archive unreachable (" + flags.backlog() + " batches on disk)" : "")
                        + (flags.dropped() > 0 ? ", " + flags.dropped() + " dropped" : "") + ".");
                List<PlayerWatch> all = new ArrayList<>(service.watches());
                all.sort(Comparator.comparing(PlayerWatch::level).reversed().thenComparing(PlayerWatch::name));
                if (all.isEmpty()) {
                    sender.sendMessage("Nobody is being watched.");
                }
                all.stream().limit(15).forEach(w -> sender.sendMessage(line(w)));
            }
            case "level" -> {
                if (args.length < 3 || WatchLevel.byKey(args[2]) == null) {
                    sender.sendMessage("Usage: /watch level <player> <rest|normal|alert|close>");
                    return;
                }
                OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(args[1]);
                if (target == null) {
                    sender.sendMessage("Unknown player " + args[1] + ".");
                    return;
                }
                WatchLevel level = WatchLevel.byKey(args[2]);
                String name = target.getName() == null ? args[1] : target.getName();
                service.force(target.getUniqueId(), name, level);
                sender.sendMessage(name + " is now watched at level " + level.key() + ".");
            }
            case "reload" -> {
                plugin.reload();
                sender.sendMessage("DbsdwWatch config reloaded.");
            }
            case "site" -> site(sender, service, args);
            default -> sender.sendMessage("Usage: /watch [status [player] | level <player> <level> | reload | site]");
        }
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        if (args.length <= 1) {
            return List.of("status", "level", "reload", "site");
        }
        if (args[0].equalsIgnoreCase("site")) {
            if (args.length == 2) {
                return SITE_ACTIONS;
            }
            if (args.length == 4 && (args[1].equalsIgnoreCase("add") || args[1].equalsIgnoreCase("role"))) {
                return ROLES;
            }
            return args.length == 3 ? Bukkit.getOnlinePlayers().stream().map(Player::getName).toList() : List.of();
        }
        if (args.length == 2) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("level")) {
            return List.of("rest", "normal", "alert", "close");
        }
        return List.of();
    }

    private static final List<String> SITE_ACTIONS = List.of("add", "reset", "role", "remove", "list");
    private static final List<String> ROLES = List.of("viewer", "staff", "admin");
    private static final String SITE_USAGE = "Usage: /watch site add <name> [viewer|staff|admin] | reset <name> | "
            + "role <name> <viewer|staff|admin> | remove <name> | list";

    /** Account admin for cheats.dbsdw.com, done by the decider; the answer comes back asynchronously. */
    private static void site(CommandSender sender, WatchService service, String[] args) {
        String action = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "";
        if (!SITE_ACTIONS.contains(action) || (!action.equals("list") && args.length < 3)
                || (action.equals("role") && args.length < 4)) {
            sender.sendMessage(SITE_USAGE);
            return;
        }
        com.google.gson.JsonObject request = new com.google.gson.JsonObject();
        request.addProperty("action", action);
        if (args.length >= 3) {
            request.addProperty("user", args[2]);
        }
        if (args.length >= 4) {
            String role = args[3].toLowerCase(Locale.ROOT);
            if (!ROLES.contains(role)) {
                sender.sendMessage("Role must be viewer, staff or admin.");
                return;
            }
            request.addProperty("role", role);
        }
        request.addProperty("by", sender.getName());
        service.settings().decider().siteUsers(request).whenComplete((answer, error) -> {
            if (error != null) {
                Throwable cause = error.getCause() != null ? error.getCause() : error;
                sender.sendMessage("cheats.dbsdw.com: " + cause.getMessage());
                return;
            }
            if (answer.has("message")) {
                sender.sendMessage("cheats.dbsdw.com: " + answer.get("message").getAsString());
            }
            if (answer.has("users")) {
                for (var u : answer.getAsJsonArray("users")) {
                    sender.sendMessage(" - " + u.getAsString());
                }
            }
            if (answer.has("link")) {
                sender.sendMessage(net.kyori.adventure.text.Component.text("Setup link (one use, 24 h): ")
                        .append(net.kyori.adventure.text.Component.text(answer.get("link").getAsString())
                                .clickEvent(net.kyori.adventure.text.event.ClickEvent.openUrl(
                                        answer.get("link").getAsString()))
                                .color(net.kyori.adventure.text.format.NamedTextColor.AQUA)));
            }
        });
    }

    private static PlayerWatch find(WatchService service, String name) {
        for (PlayerWatch w : service.watches()) {
            if (w.name().equalsIgnoreCase(name)) {
                return w;
            }
        }
        return null;
    }

    private static String line(PlayerWatch w) {
        Answer a = w.lastAnswer();
        String last = a == null ? "no answer yet"
                : String.format(Locale.ROOT, "last: %s (cheat %.0f%%, false alarm %.0f%%)",
                        a.verdict().name().toLowerCase(Locale.ROOT), a.realCheat() * 100, a.falseAlarm() * 100);
        return w.name() + ": " + w.level().key() + ", " + w.pendingCount() + " flags waiting, " + last;
    }
}
