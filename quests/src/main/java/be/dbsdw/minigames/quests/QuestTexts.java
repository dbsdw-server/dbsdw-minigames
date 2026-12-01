package be.dbsdw.minigames.quests;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.progress.Rank;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.entity.Player;

/** Quest texts for one viewer: quest.yml texts in their language, tier names and colours. */
final class QuestTexts {
    private static final MiniMessage MINI = MiniMessage.miniMessage();
    private final LangMessages messages;

    QuestTexts(LangMessages messages) {
        this.messages = messages;
    }

    LangMessages messages() {
        return messages;
    }

    Component text(Player viewer, Text text) {
        return MINI.deserialize(text.get(messages.lang(viewer)));
    }

    Component name(Player viewer, Quest quest) {
        return text(viewer, quest.name()).colorIfAbsent(color(quest.tier()));
    }

    static TextColor color(Rank tier) {
        return TextColor.fromHexString(tier.color());
    }

    String tierName(Player viewer, Rank tier) {
        return messages.raw(viewer, "tier." + tier.key());
    }

    /** {@code <tier>} as the coloured tier name. */
    TagResolver tierTag(Player viewer, Rank tier) {
        return Placeholder.component("tier", Component.text(tierName(viewer, tier)).color(color(tier)));
    }

    TagResolver questTag(Player viewer, Quest quest) {
        return Placeholder.component("quest", name(viewer, quest));
    }

    static BossBar.Color barColor(Rank tier) {
        return switch (tier) {
            case BEGINNER -> BossBar.Color.GREEN;
            case APPRENTICE -> BossBar.Color.BLUE;
            case SKILLED -> BossBar.Color.WHITE;
            case EXPERT -> BossBar.Color.PURPLE;
            case MASTER -> BossBar.Color.YELLOW;
        };
    }
}
