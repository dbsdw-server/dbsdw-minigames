package be.dbsdw.minigames.quests;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.progress.ProfileSection;
import be.dbsdw.minigames.progress.ProgressService;
import be.dbsdw.minigames.survivalcore.Items;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.File;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** DbsdwQuests: survival quests from beginner to master, on DbsdwProgress (tracking) and DbsdwSurvival (look). */
public final class QuestsPlugin extends JavaPlugin {
    private LangMessages messages;
    private PlayerStore store;
    private QuestService service;
    private ProgressService progress;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new File(getDataFolder(), "quests.yml").exists()) {
            saveResource("quests.yml", false);
        }
        messages = LangMessages.load(this);
        progress = ProgressService.get();
        store = new PlayerStore(getDataFolder(), getLogger());
        QuestLoader loader = loader();
        QuestBook book = loader.load(YamlConfiguration.loadConfiguration(new File(getDataFolder(), "quests.yml")));
        loader.problems().forEach(p -> getLogger().warning("quests.yml: " + p));
        service = new QuestService(this, store, progress, book, messages);
        QuestTexts texts = new QuestTexts(messages);
        QuestTracker tracker = new QuestTracker(service, progress, texts);
        QuestMenus menus = new QuestMenus(service, tracker, texts);
        progress.onCheck(tracker::check);
        getServer().getPluginManager().registerEvents(store, this);
        getServer().getPluginManager().registerEvents(tracker, this);
        progress.addProfileSection(new ProfileSection() {
            @Override
            public ItemStack icon(Player viewer) {
                return Items.item(Material.WRITABLE_BOOK, messages.get(viewer, "profile.button"),
                        List.of(messages.get(viewer, "profile.button-lore",
                                Placeholder.unparsed("claimed", Integer.toString(service.progress(viewer).claimedCount())),
                                Placeholder.unparsed("total", Integer.toString(service.book().storyCount())))));
            }

            @Override
            public void click(Player viewer) {
                be.dbsdw.minigames.survivalcore.Guide.gate(viewer, "quests", () -> menus.openBook(viewer));
            }
        });
        QuestsCommand command = new QuestsCommand(this, service, menus, messages);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register("quests", "Survival quests", List.of("q", "quest"), command));
        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new QuestPlaceholders(this, service, store).register();
        }
        Bukkit.getAsyncScheduler().runAtFixedRate(this, task -> store.flush(), 60, 60, TimeUnit.SECONDS);
        getLogger().info("DbsdwQuests " + getPluginMeta().getVersion() + " enabled with " + book.all().size() + " quests");
    }

    /** Reloads config.yml and quests.yml; returns the problems found (those quests are skipped). */
    List<String> reloadQuests() {
        reloadConfig();
        QuestLoader loader = loader();
        QuestBook book = loader.load(YamlConfiguration.loadConfiguration(new File(getDataFolder(), "quests.yml")));
        service.reload(book);
        return loader.problems();
    }

    private QuestLoader loader() {
        return new QuestLoader(QuestsPlugin::expand, progress::statProblem,
                m -> Material.matchMaterial(m) == null ? "unknown material " + m : null,
                progress::counterProblem, progress::enchantmentProblem).advancements(a -> {
                    NamespacedKey key = NamespacedKey.fromString(a);
                    return key == null || Bukkit.getAdvancement(key) == null ? "unknown advancement " + a : null;
                });
    }

    /** {@code #logs} → every material in the block (or else item) tag {@code minecraft:logs}; plain names stay. */
    private static List<String> expand(String entry) {
        if (!entry.startsWith("#")) {
            return List.of(entry);
        }
        NamespacedKey key = NamespacedKey.fromString(entry.substring(1));
        Tag<Material> tag = key == null ? null : Bukkit.getTag(Tag.REGISTRY_BLOCKS, key, Material.class);
        if (tag == null && key != null) {
            tag = Bukkit.getTag(Tag.REGISTRY_ITEMS, key, Material.class);
        }
        if (tag == null) {
            throw new IllegalArgumentException("unknown tag " + entry);
        }
        return tag.getValues().stream().sorted(Comparator.comparing(Material::name)).map(Material::name).toList();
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
