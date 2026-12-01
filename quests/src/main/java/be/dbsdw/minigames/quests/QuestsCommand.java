package be.dbsdw.minigames.quests;

import be.dbsdw.minigames.lang.LangMessages;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /quests} opens the quest book; {@code /quests claim <id>} is the chat [Claim] button;
 * {@code /quests admin reload|reset <player>} for staff.
 */
final class QuestsCommand implements BasicCommand {
    static final String ADMIN = "dbsdwquests.admin";

    private final QuestsPlugin plugin;
    private final QuestService service;
    private final QuestMenus menus;
    private final LangMessages messages;

    QuestsCommand(QuestsPlugin plugin, QuestService service, QuestMenus menus, LangMessages messages) {
        this.plugin = plugin;
        this.service = service;
        this.menus = menus;
        this.messages = messages;
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        if (args.length >= 2 && args[0].equalsIgnoreCase("admin") && sender.hasPermission(ADMIN)) {
            admin(sender, args);
            return;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Only players can open the quests."));
            return;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("claim")) {
            Quest quest = service.book().quest(args[1]);
            if (quest != null) {
                menus.openQuest(player, quest);
            }
            return;
        }
        be.dbsdw.minigames.survivalcore.Guide.gate(player, "quests", () -> menus.openBook(player));
    }

    private void admin(CommandSender sender, String[] args) {
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "reload" -> {
                List<String> problems = plugin.reloadQuests();
                sender.sendMessage(messages.get(sender, "admin.reloaded",
                        Placeholder.unparsed("count", Integer.toString(service.book().all().size())),
                        Placeholder.unparsed("problems", Integer.toString(problems.size()))));
                problems.forEach(p -> sender.sendMessage(Component.text(" - " + p)));
            }
            case "reset" -> {
                Player target = args.length >= 3 ? Bukkit.getPlayerExact(args[2]) : null;
                if (target == null) {
                    sender.sendMessage(messages.get(sender, "admin.no-player"));
                    return;
                }
                service.progress(target).reset();
                sender.sendMessage(messages.get(sender, "admin.reset", Placeholder.unparsed("player", target.getName())));
            }
            default -> sender.sendMessage(messages.get(sender, "admin.usage"));
        }
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        if (!source.getSender().hasPermission(ADMIN)) {
            return List.of();
        }
        if (args.length <= 1) {
            return List.of("admin");
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("admin")) {
            return List.of("reload", "reset");
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("reset")) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        }
        return List.of();
    }
}
