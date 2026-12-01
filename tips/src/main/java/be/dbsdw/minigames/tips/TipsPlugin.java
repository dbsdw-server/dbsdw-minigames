package be.dbsdw.minigames.tips;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.survivalcore.Guide;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * DbsdwTips: survival tips that come when they fit and stop once done, first-time explanations (Welcome, Quests,
 * Collections) with picture cards, {@code /tips} and {@code /tutorial}.
 */
public final class TipsPlugin extends JavaPlugin {
    static final String ADMIN = "dbsdwtips.admin";

    private LangMessages messages;
    private TipService service;

    @Override
    public void onEnable() {
        messages = LangMessages.load(this);
        service = new TipService(this, messages);
        TipsMenu menu = new TipsMenu(service);
        service.menu(menu);
        boolean authMe = hookAuthMe();
        getServer().getPluginManager().registerEvents(new TipListener(service, !authMe), this);
        Guide.install(service);
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.getScheduler().run(this, task -> service.start(player), null);
        }
        BasicCommand tips = new BasicCommand() {
            @Override
            public void execute(CommandSourceStack source, String[] args) {
                tipsCommand(source.getSender(), args, menu);
            }

            @Override
            public Collection<String> suggest(CommandSourceStack source, String[] args) {
                if (!source.getSender().hasPermission(ADMIN)) {
                    return List.of();
                }
                if (args.length <= 1) {
                    return List.of("trigger", "reset");
                }
                if (args.length == 3 && args[0].equalsIgnoreCase("trigger")) {
                    return Tips.ALL.stream().map(Tip::id).toList();
                }
                if (args.length == 2) {
                    List<String> names = new ArrayList<>(List.of("*"));
                    Bukkit.getOnlinePlayers().forEach(p -> names.add(p.getName()));
                    return names;
                }
                return List.of();
            }
        };
        BasicCommand tutorial = (source, args) -> {
            if (source.getSender() instanceof Player player) {
                service.tutorialMenu(player);
            }
        };
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            event.registrar().register("tips", "Survival tips", List.of("tip"), tips);
            event.registrar().register("tutorial", "Replay a first-time explanation", List.of("uitleg"), tutorial);
        });
        getLogger().info("DbsdwTips " + getPluginMeta().getVersion() + " enabled with " + Tips.ALL.size() + " tips"
                + (authMe ? " (Welcome after the AuthMe login)" : ""));
    }

    /**
     * Opens the Welcome after AuthMe's login instead of on join, without a compile dependency on AuthMe: the event
     * class is looked up by name. False when AuthMe is not there.
     */
    private boolean hookAuthMe() {
        Plugin authMe = getServer().getPluginManager().getPlugin("AuthMe");
        if (authMe == null || !authMe.isEnabled()) {
            return false;
        }
        try {
            Class<? extends Event> login = Class.forName("fr.xephi.authme.events.LoginEvent", true,
                    authMe.getClass().getClassLoader()).asSubclass(Event.class);
            java.lang.reflect.Method getPlayer = login.getMethod("getPlayer");
            getServer().getPluginManager().registerEvent(login, new Listener() { }, EventPriority.MONITOR, (listener, event) -> {
                if (!login.isInstance(event)) {
                    return;
                }
                try {
                    if (getPlayer.invoke(event) instanceof Player player) {
                        service.welcome(player);
                    }
                } catch (ReflectiveOperationException e) {
                    getLogger().warning("AuthMe login event: " + e);
                }
            }, this);
            return true;
        } catch (ReflectiveOperationException | ClassCastException e) {
            getLogger().warning("AuthMe found but its LoginEvent not (" + e + "); the Welcome opens on join");
            return false;
        }
    }

    private void tipsCommand(CommandSender sender, String[] args, TipsMenu menu) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        if (sender.hasPermission(ADMIN) && (sub.equals("trigger") || sub.equals("reset"))) {
            admin(sender, sub, args);
            return;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("/tips trigger <player|*> <tip> | /tips reset <player>"));
            return;
        }
        Tip tip = args.length >= 2 ? Tips.get(args[1].toLowerCase(Locale.ROOT)) : null;
        switch (sub) {
            case "more" -> {
                if (tip != null) {
                    service.showTip(player, tip);
                }
            }
            case "gotit" -> {
                if (tip != null) {
                    service.gotIt(player, tip.id());
                }
            }
            default -> menu.open(player);
        }
    }

    private void admin(CommandSender sender, String sub, String[] args) {
        if (sub.equals("reset")) {
            Player target = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : null;
            if (target == null) {
                sender.sendMessage(Component.text("That player is not online."));
                return;
            }
            target.getScheduler().run(this, task -> service.reset(target), null);
            sender.sendMessage(Component.text("Tips and explanations of " + target.getName() + " reset."));
            return;
        }
        Tip tip = args.length >= 3 ? Tips.get(args[2].toLowerCase(Locale.ROOT)) : null;
        if (tip == null) {
            sender.sendMessage(Component.text("/tips trigger <player|*> <tip>"));
            return;
        }
        List<Player> targets = new ArrayList<>();
        if (args[1].equals("*")) {
            targets.addAll(Bukkit.getOnlinePlayers());
        } else {
            Player target = Bukkit.getPlayerExact(args[1]);
            if (target != null) {
                targets.add(target);
            }
        }
        for (Player target : targets) {
            target.getScheduler().run(this, task -> service.queue(target, tip.id()), null);
        }
        sender.sendMessage(Component.text("Tip " + tip.id() + " queued for " + targets.size() + " player(s)."));
    }

    @Override
    public void onDisable() {
        if (service != null) {
            Guide.uninstall(service);
            service.stopAll();
        }
        if (messages != null) {
            messages.close();
        }
    }
}
