package be.dbsdw.minigames.paintball.tutorial;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.core.pack.PackItems;
import be.dbsdw.minigames.paintball.PackAssets;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/**
 * The dialogs of the Verfbom intro and /tutorial: a picture from the resource pack on top (see
 * {@link #card}), the text under it, sometimes a pack item with its explanation, and buttons. Every
 * button answers on the server (a new dialog, or closing it), so the dialogs wait for that answer
 * instead of closing and opening again.
 */
final class TutorialDialogs {
    /** Width of the text under a picture, a bit wider than the 176 px picture. */
    private static final int TEXT_WIDTH = 220;
    private static final int BUTTON_WIDTH = 150;
    private static final ClickCallback.Options CLICKS = ClickCallback.Options.builder()
            .uses(ClickCallback.UNLIMITED_USES).lifetime(Duration.ofMinutes(30)).build();

    /** One button: its label and tooltip message keys, and what a click does. */
    record Button(String key, Consumer<Player> onClick) {}

    /** A pack item with its explanation, shown under the text. */
    record Item(ItemStack stack, Component text) {}

    private final Plugin plugin;
    private final LangMessages messages;

    TutorialDialogs(Plugin plugin, LangMessages messages) {
        this.plugin = plugin;
        this.messages = messages;
    }

    /**
     * A picture from the tutorial font: 8 lines of one glyph each, without the text shadow (which would
     * draw a dark copy of the whole picture one pixel off).
     */
    static Component card(char first) {
        StringBuilder strips = new StringBuilder();
        for (int i = 0; i < PackAssets.CARD_STRIPS; i++) {
            if (i > 0) {
                strips.append('\n');
            }
            strips.append((char) (first + i));
        }
        return Component.text(strips.toString(), Style.style().font(PackAssets.TUTORIAL_FONT)
                .color(NamedTextColor.WHITE).shadowColor(ShadowColor.none()).build());
    }

    static ItemStack packItem(String model) {
        return PackItems.item(Material.PAPER, model, null);
    }

    Item item(Player player, String model, String key, TagResolver... resolvers) {
        return new Item(packItem(model), messages.get(player, key, resolvers));
    }

    /**
     * Shows a dialog: title, picture, text, items and buttons (two per row; an odd last one alone).
     * Escape closes it.
     */
    void show(Player player, Component title, char picture, Component text, List<Item> items, List<Button> buttons) {
        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.plainMessage(card(picture), TEXT_WIDTH));
        body.add(DialogBody.plainMessage(text, TEXT_WIDTH));
        for (Item item : items) {
            body.add(DialogBody.item(item.stack())
                    .description(DialogBody.plainMessage(item.text(), TEXT_WIDTH - 40))
                    .showDecorations(false).showTooltip(false).build());
        }
        List<ActionButton> actions = new ArrayList<>();
        for (Button b : buttons) {
            actions.add(ActionButton.builder(messages.get(player, b.key()))
                    .tooltip(messages.get(player, b.key() + "-tooltip"))
                    .width(BUTTON_WIDTH)
                    .action(DialogAction.customClick((response, audience) -> {
                        if (audience instanceof Player p) {
                            // Answer on the main thread, whichever thread the click came in on.
                            Bukkit.getScheduler().runTask(plugin, () -> {
                                if (p.isOnline()) {
                                    b.onClick().accept(p);
                                }
                            });
                        }
                    }, CLICKS))
                    .build());
        }
        DialogBase base = DialogBase.builder(title)
                .canCloseWithEscape(true)
                .pause(false)
                // NONE, not WAIT_FOR_RESPONSE: the dialog stays until the server replaces or closes it, so a lost
                // answer can never leave the player on the "Waiting for Server" screen.
                .afterAction(DialogBase.DialogAfterAction.NONE)
                .body(body)
                .build();
        Dialog dialog = Dialog.create(factory -> factory.empty().base(base)
                .type(DialogType.multiAction(actions).columns(Math.min(2, Math.max(1, actions.size()))).build()));
        player.showDialog(dialog);
    }
}
