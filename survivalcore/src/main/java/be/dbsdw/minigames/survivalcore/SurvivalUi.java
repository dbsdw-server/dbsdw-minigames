package be.dbsdw.minigames.survivalcore;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * The look shared by the survival plugins (quests, progress, collections). With the survival pack loaded menus get
 * drawn backgrounds, bars are drawn glyphs, items use our models and sounds are our own; without it everything falls
 * back to vanilla (glass borders, text bars, vanilla sounds), so the pack stays optional.
 *
 * <p>Get it with {@link #get()} from a plugin that depends on DbsdwSurvival.
 */
public final class SurvivalUi {
    public static final Key FONT = Key.key("dbsdw", "survival");
    /** Space glyphs in {@link #FONT}: back 8 px before a background, back 169 px after it. */
    static final String BEFORE_BACKGROUND = "";
    static final String AFTER_BACKGROUND = "";
    static final String BAR_FULL = "";
    static final String BAR_EMPTY = "";
    static final TextColor TITLE_COLOR = TextColor.color(0x3F2A14);
    /** The progress plaque drawn above a menu (176 px, advance 177), its 3 px fill piece and pixel digits 0-9 and %. */
    static final String PLAQUE = "\ue205";
    static final String PLAQUE_FILL = "\ue212";
    static final char DIGIT_ZERO = '\ue220';
    static final char PERCENT = '\ue22a';
    /** Bar pieces in the plaque's track (126 px). */
    static final int PLAQUE_PIECES = 42;
    /** The plaque's text area, in px from the title start (menu x 8): 131..163. */
    static final int TEXT_LEFT = 131;
    static final int TEXT_WIDTH = 33;
    static final TextColor EMPTY_COLOR = TextColor.color(0x3B3B3B);

    /** A drawn 6-row menu background in the survival pack. */
    public enum Background {
        QUESTS(""),
        QUEST_TIER(""),
        QUEST_DETAIL(""),
        PROFILE(""),
        COLLECTIONS(""),
        /** Daily and weekly quests: no slots in rows 1-4 (quests are drawn per row), only the top and back. */
        QUEST_PERIODIC("");

        private final String glyph;

        Background(String glyph) {
            this.glyph = glyph;
        }

        public String glyph() {
            return glyph;
        }
    }

    private final Set<UUID> withPack = ConcurrentHashMap.newKeySet();

    SurvivalUi() {}

    public static SurvivalUi get() {
        SurvivalUi ui = Bukkit.getServicesManager().load(SurvivalUi.class);
        if (ui == null) {
            throw new IllegalStateException("DbsdwSurvival is not enabled");
        }
        return ui;
    }

    /** True once the player's client reported the survival pack as loaded. */
    public boolean hasPack(Player player) {
        return withPack.contains(player.getUniqueId());
    }

    void packLoaded(UUID id, boolean loaded) {
        if (loaded) {
            withPack.add(id);
        } else {
            withPack.remove(id);
        }
    }

    /** A menu title: the drawn background plus the title text, or just the text without the pack. */
    public Component title(Player player, Background background, Component title) {
        if (!hasPack(player)) {
            return title;
        }
        return Component.text()
                .append(Component.text(BEFORE_BACKGROUND + background.glyph() + AFTER_BACKGROUND)
                        .font(FONT).color(NamedTextColor.WHITE))
                .append(title.colorIfAbsent(TITLE_COLOR))
                .build();
    }

    /** One goal's wide bar in the quest detail: how full, in which colour. */
    public record GoalBar(double fraction, TextColor color) {}

    /**
     * Like {@link #title(Player, Background, Component, double, TextColor)}, plus a wide bar per goal row in the quest
     * detail (rows 1-4: the goal's slot in column 1, the bar over columns 2-7). Without the pack the rows are left
     * out: the goal items show their bars in their lore.
     */
    public Component title(Player player, Background background, Component title, double fraction, TextColor color,
                           List<GoalBar> rows) {
        int percent = Bars.percent(fraction);
        if (!hasPack(player)) {
            return title.append(Component.text(" · " + percent + "%", NamedTextColor.DARK_GRAY));
        }
        int pieces = Bars.filled(fraction, PLAQUE_PIECES);
        TextComponent.Builder out = Component.text()
                .append(Component.text(Plaque.layout(background.glyph()), NamedTextColor.WHITE).font(FONT))
                .append(Component.text(Plaque.fill(pieces), color).font(FONT))
                .append(Component.text(Plaque.text(pieces, percent), TITLE_COLOR).font(FONT));
        for (int i = 0; i < rows.size() && i < GoalRows.ROWS; i++) {
            GoalBar bar = rows.get(i);
            int filled = Bars.filled(bar.fraction(), GoalRows.PIECES);
            out.append(Component.text(GoalRows.row(i + 1), NamedTextColor.WHITE).font(FONT))
                    .append(Component.text(GoalRows.fill(i + 1, filled), bar.color()).font(FONT))
                    .append(Component.text(GoalRows.back(filled)).font(FONT));
        }
        return out.append(title.colorIfAbsent(TITLE_COLOR)).build();
    }

    /**
     * A menu title with a progress plaque floating above the menu: a bar filled to {@code fraction} in {@code color}
     * and the percentage. Without the pack: the title followed by the percentage.
     */
    public Component title(Player player, Background background, Component title, double fraction, TextColor color) {
        return title(player, background, title, fraction, color, List.of());
    }

    /** A progress bar of {@code segments} pieces, filled in {@code color}. */
    public Component bar(Player player, double fraction, int segments, TextColor color) {
        int filled = Bars.filled(fraction, segments);
        if (hasPack(player)) {
            return Component.text()
                    .append(Component.text(BAR_FULL.repeat(filled)).font(FONT).color(color))
                    .append(Component.text(BAR_EMPTY.repeat(segments - filled)).font(FONT).color(EMPTY_COLOR))
                    .build();
        }
        return Component.text()
                .append(Component.text("▮".repeat(filled)).color(color))
                .append(Component.text("▮".repeat(segments - filled)).color(EMPTY_COLOR))
                .build();
    }

    public void play(Player player, UiSound sound) {
        player.playSound(sound.sound(hasPack(player)), net.kyori.adventure.sound.Sound.Emitter.self());
    }

    /** Gives the item our model {@code dbsdw:<model>} when the player has the pack; the item itself otherwise. */
    public ItemStack icon(Player player, ItemStack item, String model) {
        return hasPack(player) ? Items.model(item, model) : item;
    }
}
