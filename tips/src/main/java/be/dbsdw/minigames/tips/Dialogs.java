package be.dbsdw.minigames.tips;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.survivalcore.SurvivalUi;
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
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/**
 * Dialogs in the style of the Verfbom tutorial: a picture card on top (only with the survival pack), the text under
 * it, sometimes an item with a line next to it, and buttons that answer on the server.
 */
final class Dialogs {
    /** Width of the text under a picture, a bit wider than the 176 px picture. */
    private static final int TEXT_WIDTH = 230;
    private static final int BUTTON_WIDTH = 150;
    private static final ClickCallback.Options CLICKS = ClickCallback.Options.builder()
            .uses(ClickCallback.UNLIMITED_USES).lifetime(Duration.ofMinutes(30)).build();

    /** One button: its label message key (its tooltip is {@code key-tooltip}) and what a click does. */
    record Button(String key, Consumer<Player> onClick) {}

    /** An item shown under the text with a line beside it. */
    record Item(ItemStack stack, Component text) {}

    private final Plugin plugin;
    private final LangMessages messages;

    Dialogs(Plugin plugin, LangMessages messages) {
        this.plugin = plugin;
        this.messages = messages;
    }

    /** Shows a dialog; {@code card} is a card number or -1 for none. Escape closes it. */
    void show(Player player, Component title, int card, Component text, List<Item> items, List<Button> buttons) {
        show(player, title, card >= 0 ? Cards.card(card) : null, text, items, buttons);
    }

    /** {@link #show} with any picture card (for example {@link Cards#claimCard}); null for none. */
    void show(Player player, Component title, Component card, Component text, List<Item> items, List<Button> buttons) {
        List<DialogBody> body = new ArrayList<>();
        if (card != null && SurvivalUi.get().hasPack(player)) {
            body.add(DialogBody.plainMessage(card, TEXT_WIDTH));
        }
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
                            // Answer on the player's own thread (Folia), whichever thread the click came in on.
                            p.getScheduler().run(plugin, task -> b.onClick().accept(p), null);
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
