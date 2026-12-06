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

/** {@code /watch [status [player] | level <player> <rest|normal|alert|close> | reload]}, staff only. */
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
            default -> sender.sendMessage("Usage: /watch [status [player] | level <player> <level> | reload]");
        }
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        if (args.length <= 1) {
            return List.of("status", "level", "reload");
        }
        if (args.length == 2) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("level")) {
            return List.of("rest", "normal", "alert", "close");
        }
        return List.of();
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
