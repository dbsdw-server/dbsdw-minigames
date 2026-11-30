package be.dbsdw.minigames.lang;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.entity.Player;
import org.bukkit.NamespacedKey;

/** {@code /language [en|nl|auto]} (alias {@code /taal}). */
final class LangCommand implements BasicCommand {
    private final LanguageService languages;
    private final LangMessages messages;
    private final NamespacedKey cookie;

    LangCommand(LanguageService languages, LangMessages messages, NamespacedKey cookie) {
        this.languages = languages;
        this.messages = messages;
        this.cookie = cookie;
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        if (!(source.getSender() instanceof Player player)) {
            source.getSender().sendMessage(messages.get(Lang.EN, "language.only-players"));
            return;
        }
        if (args.length == 0) {
            Lang now = languages.of(player);
            player.sendMessage(messages.get(now, "language.current",
                    Placeholder.parsed("language", messages.raw(now, "language.name." + now.code())),
                    Placeholder.parsed("mode", messages.raw(now, languages.choice(player.getUniqueId()).isPresent()
                            ? "language.mode-chosen" : "language.mode-auto"))));
            return;
        }
        String arg = args[0].toLowerCase(Locale.ROOT);
        if (arg.equals("auto")) {
            Lang lang = languages.clearChoice(player.getUniqueId(), player.locale().toString(),
                    player.getAddress() == null ? null : player.getAddress().getAddress());
            player.storeCookie(cookie, CookieCodec.encodeAuto());
            player.sendMessage(messages.get(lang, "language.auto",
                    Placeholder.parsed("language", messages.raw(lang, "language.name." + lang.code()))));
            return;
        }
        Lang.parse(arg).ifPresentOrElse(lang -> {
            languages.choose(player.getUniqueId(), lang);
            player.storeCookie(cookie, CookieCodec.encode(lang));
            player.sendMessage(messages.get(lang, "language.set",
                    Placeholder.parsed("language", messages.raw(lang, "language.name." + lang.code()))));
        }, () -> player.sendMessage(messages.get(player, "language.unknown")));
    }

    @Override
    public java.util.Collection<String> suggest(CommandSourceStack source, String[] args) {
        if (args.length <= 1) {
            String typed = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            return List.of("en", "nl", "auto").stream().filter(s -> s.startsWith(typed)).toList();
        }
        return List.of();
    }
}
