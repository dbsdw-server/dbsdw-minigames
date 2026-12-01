package be.dbsdw.minigames.collections;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.progress.ProfileSection;
import be.dbsdw.minigames.progress.ProgressService;
import be.dbsdw.minigames.survivalcore.Items;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.File;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** DbsdwCollections: discover every item and creature, level each one up, on DbsdwProgress and DbsdwSurvival. */
public final class CollectionsPlugin extends JavaPlugin {
    static final String ADMIN = "dbsdwcollections.admin";

    private LangMessages messages;
    private CollectionStore store;
    private CollectionService service;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new File(getDataFolder(), "collections.yml").exists()) {
            saveResource("collections.yml", false);
        }
        messages = LangMessages.load(this);
        ProgressService progress = ProgressService.get();
        store = new CollectionStore(getDataFolder(), getLogger());
        service = new CollectionService(this, store, progress, load());
        CollectionTracker tracker = new CollectionTracker(service, messages);
        CollectionMenus menus = new CollectionMenus(service, messages);
        progress.onCheck(tracker::check);
        getServer().getPluginManager().registerEvents(store, this);
        getServer().getPluginManager().registerEvents(tracker, this);
        progress.addProfileSection(new ProfileSection() {
            @Override
            public ItemStack icon(Player viewer) {
                return Items.item(Material.BUNDLE, messages.get(viewer, "profile.button"),
                        List.of(messages.get(viewer, "profile.button-lore",
                                Placeholder.unparsed("done", Integer.toString(service.data(viewer).discoveredCount())),
                                Placeholder.unparsed("total", Integer.toString(service.book().all().size())))));
            }

            @Override
            public void click(Player viewer) {
                be.dbsdw.minigames.survivalcore.Guide.gate(viewer, "collections", () -> menus.openMain(viewer));
            }
        });
        BasicCommand command = new BasicCommand() {
            @Override
            public void execute(CommandSourceStack source, String[] args) {
                if (args.length >= 2 && args[0].equalsIgnoreCase("admin") && source.getSender().hasPermission(ADMIN)) {
                    admin(source, args);
                } else if (source.getSender() instanceof Player player) {
                    be.dbsdw.minigames.survivalcore.Guide.gate(player, "collections", () -> menus.openMain(player));
                }
            }

            @Override
            public Collection<String> suggest(CommandSourceStack source, String[] args) {
                if (!source.getSender().hasPermission(ADMIN)) {
                    return List.of();
                }
                return args.length <= 1 ? List.of("admin") : args.length == 2 ? List.of("reload", "reset") : List.of();
            }
        };
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register("collections", "Your survival collection", List.of("collection", "col"), command));
        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new CollectionPlaceholders(this, service, store).register();
        }
        Bukkit.getAsyncScheduler().runAtFixedRate(this, task -> store.flush(), 60, 60, TimeUnit.SECONDS);
        getLogger().info("DbsdwCollections " + getPluginMeta().getVersion() + " enabled with " + service.book().all().size() + " entries");
    }

    private CollectionBook load() {
        CollectionLoader loader = new CollectionLoader(
                m -> {
                    Material material = Material.matchMaterial(m);
                    return material == null || !material.isItem() ? "unknown item " + m : null;
                },
                e -> Registry.ENTITY_TYPE.get(NamespacedKey.minecraft(e.toLowerCase(Locale.ROOT))) == null ? "unknown creature " + e : null);
        CollectionBook book = loader.load(YamlConfiguration.loadConfiguration(new File(getDataFolder(), "collections.yml")));
        loader.problems().forEach(p -> getLogger().warning("collections.yml: " + p));
        return book;
    }

    private void admin(CommandSourceStack source, String[] args) {
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "reload" -> {
                reloadConfig();
                service.reload(load());
                source.getSender().sendMessage(Component.text("Collections reloaded: " + service.book().all().size() + " entries."));
            }
            case "reset" -> {
                Player target = args.length >= 3 ? Bukkit.getPlayerExact(args[2]) : null;
                if (target == null) {
                    source.getSender().sendMessage(Component.text("That player is not online."));
                    return;
                }
                store.get(target.getUniqueId()).reset();
                source.getSender().sendMessage(Component.text("Collection progress of " + target.getName() + " reset."));
            }
            default -> source.getSender().sendMessage(Component.text("/collections admin reload | reset <player>"));
        }
    }

    @Override
    public void onDisable() {
        if (store != null) {
            store.flush();
        }
        if (messages != null) {
            messages.close();
        }
    }
}
