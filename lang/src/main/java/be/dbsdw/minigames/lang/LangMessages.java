package be.dbsdw.minigames.lang;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.net.InetAddress;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.Locale;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.translation.Argument;
import net.kyori.adventure.translation.GlobalTranslator;
import net.kyori.adventure.translation.Translator;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * A plugin's texts in both languages: {@code messages_en.yml} and {@code messages_nl.yml}, MiniMessage format,
 * looked up for the viewer's language with the chain viewer language, English, Dutch, key (see {@link TextBook}).
 *
 * <p>Each bundled file carries a {@code version}. When the server's copy is older it is renamed to
 * {@code messages_<code>.yml.v<old>.bak} and replaced, so rewritten texts reach servers that already have the file.
 */
public final class LangMessages {
    private static final MiniMessage MINI = MiniMessage.miniMessage();

    private final TextBook book;
    private final LanguageService languages;
    private final String prefix;
    private final Translator source;
    private final java.util.Set<String> known;

    LangMessages(TextBook book, LanguageService languages, String prefix, Translator source) {
        this.book = book;
        this.languages = languages;
        this.prefix = prefix;
        this.source = source;
        this.known = TranslationBundle.keys(book);
    }

    /** Loads the plugin's two files and uses the {@link LanguageService} DbsdwLang registered, or English when it is absent. */
    public static LangMessages load(JavaPlugin plugin) {
        RegisteredServiceProvider<LanguageService> provider =
                plugin.getServer().getServicesManager().getRegistration(LanguageService.class);
        return load(plugin, provider != null ? provider.getProvider() : LanguageService.fixed(Lang.EN));
    }

    public static LangMessages load(JavaPlugin plugin, LanguageService languages) {
        Map<Lang, Map<String, String>> texts = new EnumMap<>(Lang.class);
        for (Lang lang : Lang.values()) {
            texts.put(lang, loadFile(plugin, "messages_" + lang.code() + ".yml"));
        }
        TextBook book = new TextBook(texts, key -> plugin.getLogger().warning("No text for key '" + key + "' in any language"));
        String prefix = "dbsdw." + plugin.getName().toLowerCase(Locale.ROOT) + ".";
        Translator source = TranslationBundle.build(Key.key("dbsdw", plugin.getName().toLowerCase(Locale.ROOT)), prefix, book);
        GlobalTranslator.translator().addSource(source);
        return new LangMessages(book, languages, prefix, source);
    }

    private static Map<String, String> loadFile(JavaPlugin plugin, String name) {
        Map<String, String> bundled;
        try (InputStream in = plugin.getResource(name)) {
            if (in == null) {
                throw new IllegalStateException("the jar has no " + name);
            }
            bundled = TextBook.flatten(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read the bundled " + name, e);
        }
        File file = new File(plugin.getDataFolder(), name);
        if (file.exists() && version(read(file)) < version(bundled)) {
            File backup = new File(plugin.getDataFolder(), name + ".v" + version(read(file)) + ".bak");
            try {
                Files.move(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                throw new UncheckedIOException("cannot back up the old " + name, e);
            }
            plugin.getLogger().info(name + " v" + version(read(backup)) + " replaced by v" + version(bundled)
                    + "; the old file is " + backup.getName());
        }
        if (!file.exists()) {
            plugin.saveResource(name, false);
        }
        Map<String, String> merged = new HashMap<>(bundled);
        merged.putAll(read(file));
        return merged;
    }

    private static Map<String, String> read(File file) {
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            return TextBook.flatten(reader);
        } catch (IOException e) {
            return Map.of();
        }
    }

    private static int version(Map<String, String> texts) {
        try {
            return Integer.parseInt(texts.getOrDefault("version", "0").strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * A text that Paper renders in the language of whoever it is sent to (chat, titles, action bars, boss bars,
     * inventory titles). Use it wherever there is no single viewer. Plain-text serializers and string APIs do not
     * translate it; use {@link #get(Lang, String, TagResolver...)} there.
     */
    public Component get(String key, TagResolver... resolvers) {
        if (!known.contains(key)) {
            book.raw(Lang.EN, key); // logs the missing key once
        }
        return Component.translatable(prefix + key, key, Argument.tagResolver(resolvers));
    }

    /** An item with its translatable name and lore rendered for the viewer; use it where an item is built for one player. */
    public org.bukkit.inventory.ItemStack localize(org.bukkit.inventory.ItemStack item, CommandSender viewer) {
        return ItemLocalizer.localize(item, lang(viewer));
    }

    /** Renders every item of an inventory for the viewer (Paper does not translate texts inside items). */
    public void localize(org.bukkit.inventory.Inventory inventory, CommandSender viewer) {
        ItemLocalizer.localize(inventory, lang(viewer));
    }

    /** A text rendered in a language now, for APIs that Paper does not translate (item names, plain strings). */
    public Component render(Component component, CommandSender viewer) {
        return ItemLocalizer.render(component, lang(viewer));
    }

    /** Stops serving this plugin's texts to Paper; call from onDisable. */
    public void close() {
        GlobalTranslator.translator().removeSource(source);
    }

    public Lang lang(CommandSender sender) {
        return sender instanceof Player player ? languages.of(player) : Lang.EN;
    }

    public Component get(Lang lang, String key, TagResolver... resolvers) {
        return MINI.deserialize(book.raw(lang, key), resolvers);
    }

    public Component get(CommandSender viewer, String key, TagResolver... resolvers) {
        return get(lang(viewer), key, resolvers);
    }

    /** For a player who may be offline: their saved choice, else English. */
    public Component get(UUID viewer, String key, TagResolver... resolvers) {
        return get(languages.of(viewer), key, resolvers);
    }

    /** The language for a connection that has not joined yet, from its address. */
    public Lang preLogin(UUID id, InetAddress address) {
        return languages.preLogin(id, address);
    }

    public Lang lang(UUID id) {
        return languages.of(id);
    }

    /** The raw MiniMessage text of a key, for APIs that take a string. */
    public String raw(Lang lang, String key) {
        return book.raw(lang, key);
    }

    public String raw(CommandSender viewer, String key) {
        return raw(lang(viewer), key);
    }

    /** Sends a text to every player in their own language, rendering it once per language. */
    public void broadcast(Collection<? extends Player> to, String key, TagResolver... resolvers) {
        Map<Lang, Component> rendered = new EnumMap<>(Lang.class);
        for (Player player : to) {
            player.sendMessage(rendered.computeIfAbsent(languages.of(player), lang -> get(lang, key, resolvers)));
        }
    }

    public TextBook book() {
        return book;
    }
}
