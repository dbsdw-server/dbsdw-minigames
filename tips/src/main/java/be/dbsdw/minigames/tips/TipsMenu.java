package be.dbsdw.minigames.tips;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.survivalcore.Items;
import be.dbsdw.minigames.survivalcore.Menu;
import be.dbsdw.minigames.survivalcore.SurvivalUi;
import be.dbsdw.minigames.survivalcore.UiSound;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * {@code /tips}: every tip, readable any time. Hover shows the longer explanation and whether it is done; a click
 * opens its dialog with the full text.
 */
final class TipsMenu {
    /** Rows 1-4, columns 1-7. */
    private static final int[] SLOTS = new int[28];

    static {
        int i = 0;
        for (int row = 1; row <= 4; row++) {
            for (int col = 1; col <= 7; col++) {
                SLOTS[i++] = row * 9 + col;
            }
        }
    }

    private final TipService service;
    private final LangMessages messages;

    TipsMenu(TipService service) {
        this.service = service;
        this.messages = service.messages();
    }

    void open(Player player) {
        List<Tip> tips = Tips.ALL;
        long done = tips.stream().filter(t -> service.done(player, t.id())).count();
        Menu menu = new Menu(6, messages.get(player, "tips.menu.title",
                Placeholder.unparsed("done", Long.toString(done)), Placeholder.unparsed("total", Integer.toString(tips.size()))));
        for (int i = 0; i < tips.size() && i < SLOTS.length; i++) {
            Tip tip = tips.get(i);
            menu.button(SLOTS[i], icon(player, tip), e -> {
                SurvivalUi.get().play(player, UiSound.CLICK);
                player.closeInventory();
                service.showTip(player, tip);
            });
        }
        menu.set(4, Items.item(Material.LANTERN, messages.get(player, "tips.menu.info"),
                lines(player, "tips.menu.info-lore")));
        menu.button(49, Items.item(Material.WRITTEN_BOOK, messages.get(player, "tips.menu.tutorial"),
                lines(player, "tips.menu.tutorial-lore")), e -> {
            SurvivalUi.get().play(player, UiSound.CLICK);
            player.closeInventory();
            service.tutorialMenu(player);
        });
        menu.fillEmpty(Items.filler(Material.BROWN_STAINED_GLASS_PANE));
        menu.open(player);
    }

    private ItemStack icon(Player player, Tip tip) {
        boolean done = service.done(player, tip.id());
        boolean fits = service.canShow(player, tip);
        List<Component> lore = new ArrayList<>(lines(player, "tip." + tip.id() + ".hover"));
        lore.add(Component.empty());
        lore.add(messages.get(player, done ? "tips.menu.done" : fits ? "tips.menu.todo" : "tips.menu.not-for-you"));
        lore.add(messages.get(player, "tips.menu.click"));
        Material material = Material.matchMaterial(tip.icon());
        ItemStack item = Items.item(material == null ? Material.PAPER : material,
                messages.get(player, done ? "tips.menu.name-done" : "tips.menu.name",
                        Placeholder.component("name", messages.get(player, "tip." + tip.id() + ".name"))), lore);
        return done ? Items.glow(item) : item;
    }

    /** A text split into lore lines at its line breaks (lore shows no line breaks inside one line). */
    private List<Component> lines(Player player, String key) {
        List<Component> out = new ArrayList<>();
        for (String line : messages.raw(player, key).split("\n|<newline>|<br>")) {
            out.add(MiniMessage.miniMessage().deserialize("<gray>" + line));
        }
        return out;
    }
}
