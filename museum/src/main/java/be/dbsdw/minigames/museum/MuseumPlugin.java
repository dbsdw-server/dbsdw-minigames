package be.dbsdw.minigames.museum;

import be.dbsdw.minigames.lang.LangMessages;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** DbsdwMuseum: a personal museum room for every survival player, in the void dimension dbsdw:museum. */
public final class MuseumPlugin extends JavaPlugin implements Listener {
    static final String ADMIN = "dbsdwmuseum.admin";

    private LangMessages messages;
    private Rooms rooms;
    private Display display;
    private RoomStore store;
    private RoomIndex index;
    private Travel travel;
    private MuseumMenus menus;
    private Curator curator;
    private ExhibitBook book;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        messages = LangMessages.load(this);
        String worldKey = getConfig().getString("world", "dbsdw:museum");
        NamespacedKey key = NamespacedKey.fromString(worldKey);
        World world = key == null ? null : Bukkit.getWorld(key);
        if (world == null) {
            getLogger().severe("The museum dimension " + worldKey + " is not loaded: put the datapack dbsdw-museum in "
                    + "world/datapacks and restart. DbsdwMuseum stays off.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        RoomTemplate template;
        try (InputStream room = getResource("room.txt"); InputStream exhibits = getResource("exhibits.yml")) {
            if (room == null || exhibits == null) {
                throw new IOException("room.txt or exhibits.yml missing from the jar");
            }
            template = RoomTemplate.load(room);
            book = ExhibitBook.load(yaml(exhibits));
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe("Cannot read the room: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        book.problems().forEach(p -> getLogger().warning("exhibits.yml: " + p));
        store = new RoomStore(getDataFolder(), getLogger());
        index = new RoomIndex(getDataFolder(), getLogger());
        display = new Display(this, book, store, index);
        rooms = new Rooms(this, world, template, store, index, display);
        display.bind(world, rooms::origin);
        curator = new Curator(book, store, index, display, rooms, messages, getLogger());
        menus = new MuseumMenus(book, store, index, curator, messages);
        travel = new Travel(this, rooms, store, index, book, messages, getConfig().getInt("warmup-seconds", 3),
                getConfig().getInt("combat-seconds", 10));
        menus.bind(travel);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(travel, this);
        getServer().getPluginManager().registerEvents(new Protection(this, rooms, travel), this);
        getServer().getPluginManager().registerEvents(new Interactions(rooms, book, store, index, menus, curator, messages), this);
        Gate gate = Gate.load(this, getConfig().getConfigurationSection("gate"), travel);
        if (gate != null) {
            getServer().getPluginManager().registerEvents(gate, this);
        }
        registerCommand();
        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new MuseumPlaceholders(this, book, store, index).register();
        }
        if (getServer().getPluginManager().isPluginEnabled("DbsdwProgress")) {
            ProfileHook.add(this, messages, book, store, travel);
        }
        getLogger().info("DbsdwMuseum " + getPluginMeta().getVersion() + " enabled: " + book.all().size() + " exhibits, "
                + template.blockCount() + " blocks per room, world " + world.getKey());
    }

    private static YamlConfiguration yaml(InputStream in) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        // exhibit ids contain dots
        yaml.options().pathSeparator('/');
        yaml.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        return yaml;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        index.seen(event.getPlayer().getUniqueId(), event.getPlayer().getName());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (index.roomOf(id) < 0) {
            store.forget(id);
        }
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        if (rooms.isMuseum(event.getWorld())) {
            int cx = event.getChunk().getX();
            int cz = event.getChunk().getZ();
            Bukkit.getRegionScheduler().run(this, event.getWorld(), cx, cz, task -> {
                if (event.getWorld().isChunkLoaded(cx, cz)) {
                    display.chunkLoaded(event.getWorld().getChunkAt(cx, cz));
                }
            });
        }
    }

    private void registerCommand() {
        BasicCommand command = new BasicCommand() {
            @Override
            public void execute(CommandSourceStack source, String[] args) {
                if (args.length >= 1 && args[0].equalsIgnoreCase("admin") && source.getSender().hasPermission(ADMIN)) {
                    admin(source, args);
                    return;
                }
                if (!(source.getSender() instanceof Player player)) {
                    source.getSender().sendMessage(Component.text("Only players have a museum."));
                    return;
                }
                String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
                switch (sub) {
                    case "" -> travel.visit(player, player.getUniqueId());
                    case "visit" -> visit(player, args);
                    case "browse", "top" -> menus.browse(player, 0);
                    case "list" -> menus.list(player, player.getUniqueId(), 0);
                    case "leave" -> {
                        if (rooms.isMuseum(player.getWorld())) {
                            travel.leave(player);
                        } else {
                            player.sendMessage(messages.get(player, "command.not-inside"));
                        }
                    }
                    default -> {
                        // "/museum <name>" visits too
                        if (index.byName(args[0]) != null) {
                            visit(player, new String[] {"visit", args[0]});
                        } else {
                            player.sendMessage(messages.get(player, "command.usage"));
                        }
                    }
                }
            }

            @Override
            public Collection<String> suggest(CommandSourceStack source, String[] args) {
                if (args.length <= 1) {
                    return List.of("visit", "browse", "list", "leave");
                }
                if (args.length == 2 && args[0].equalsIgnoreCase("visit")) {
                    String start = args[1].toLowerCase(Locale.ROOT);
                    return index.names().stream().filter(n -> n.toLowerCase(Locale.ROOT).startsWith(start)).limit(30).toList();
                }
                return List.of();
            }
        };
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register("museum", "Your museum: show off your best finds", List.of("collectionroom"), command));
        // /collections: every exhibit, what is on display and (gray) what is still missing
        BasicCommand collections = (source, args) -> {
            if (source.getSender() instanceof Player player) {
                menus.list(player, player.getUniqueId(), 0);
            }
        };
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register("collections", "Your collection: what your museum shows and what is missing",
                        List.of("collection", "col"), collections));
    }

    private void visit(Player player, String[] args) {
        if (args.length < 2) {
            player.sendMessage(messages.get(player, "command.usage"));
            return;
        }
        UUID owner = index.byName(args[1]);
        if (owner == null || index.roomOf(owner) < 0) {
            player.sendMessage(messages.get(player, "command.no-museum", Placeholder.unparsed("player", args[1])));
            return;
        }
        travel.visit(player, owner);
    }

    private void admin(CommandSourceStack source, String[] args) {
        String sub = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "";
        UUID owner = args.length >= 3 ? index.byName(args[2]) : null;
        switch (sub) {
            case "return" -> {
                Player target = args.length >= 3 ? Bukkit.getPlayerExact(args[2]) : null;
                if (target == null) {
                    source.getSender().sendMessage(Component.text("The player must be online (outside the museum)."));
                    return;
                }
                target.getScheduler().run(this, task -> {
                    int count = curator.returnAll(target.getUniqueId(), target);
                    source.getSender().sendMessage(Component.text("Gave " + count + " museum item(s) back to " + target.getName() + "."));
                }, null);
            }
            case "rebuild" -> {
                if (owner == null) {
                    source.getSender().sendMessage(Component.text("No museum for that name."));
                    return;
                }
                rooms.markForRebuild(owner);
                source.getSender().sendMessage(Component.text("The museum of " + args[2] + " is rebuilt at the next visit."));
            }
            default -> source.getSender().sendMessage(Component.text("/museum admin return <online player> | rebuild <player>"));
        }
    }

    @Override
    public void onDisable() {
        if (messages != null) {
            messages.close();
        }
    }
}
