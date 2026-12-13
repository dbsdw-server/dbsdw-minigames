package be.dbsdw.minigames.claims;

import be.dbsdw.minigames.lang.LangMessages;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/**
 * Dialogs in the style of DbsdwTips (text, an item with a line beside it, buttons answered on the server) with a chat
 * fallback for Bedrock players, who can't see Java dialogs.
 */
final class ClaimDialogs {
    private static final int TEXT_WIDTH = 260;
    private static final int BUTTON_WIDTH = 150;
    private static final ClickCallback.Options CLICKS = ClickCallback.Options.builder()
            .uses(ClickCallback.UNLIMITED_USES).lifetime(Duration.ofMinutes(30)).build();

    record Button(String key, Consumer<Player> onClick) {}

    record Item(ItemStack stack, Component text) {}

    private final Plugin plugin;
    private final LangMessages messages;
    private final boolean floodgate;
    /** Whether a player has the survival pack (its fonts draw the picture cards); none without DbsdwSurvival. */
    private volatile Predicate<Player> hasPack = p -> false;

    ClaimDialogs(Plugin plugin, LangMessages messages, boolean floodgate) {
        this.plugin = plugin;
        this.messages = messages;
        this.floodgate = floodgate;
    }

    void packCheck(Predicate<Player> check) {
        this.hasPack = check;
    }

    /** Java players get dialogs; Bedrock players (Floodgate, or the zero-prefixed Geyser UUIDs) get chat. */
    static boolean useDialogs(UUID player, boolean isFloodgatePlayer) {
        return !isFloodgatePlayer && !player.toString().startsWith("00000000-0000-0000");
    }

    boolean dialogs(Player p) {
        boolean bedrock = false;
        if (floodgate) {
            try {
                bedrock = org.geysermc.floodgate.api.FloodgateApi.getInstance().isFloodgatePlayer(p.getUniqueId());
            } catch (RuntimeException | NoClassDefFoundError e) {
                bedrock = false;
            }
        }
        return useDialogs(p.getUniqueId(), bedrock);
    }

    private ActionButton button(Player player, Button b) {
        return ActionButton.builder(messages.get(player, b.key()))
                .width(BUTTON_WIDTH)
                .action(DialogAction.customClick((response, audience) -> {
                    if (audience instanceof Player p) {
                        // answer on the player's own thread (Folia), whichever thread the click came in on
                        p.getScheduler().run(plugin, t -> b.onClick().accept(p), null);
                    }
                }, CLICKS))
                .build();
    }

    /** A dialog, or for Bedrock players the same text in chat with clickable buttons. */
    void show(Player player, Component title, Component text, List<Item> items, List<Button> buttons) {
        show(player, title, -1, text, items, buttons);
    }

    /** {@link #show} with picture card {@code card} ({@link ClaimCards}) above the text; -1 for none. */
    void show(Player player, Component title, int card, Component text, List<Item> items, List<Button> buttons) {
        if (!dialogs(player)) {
            player.sendMessage(Component.empty());
            player.sendMessage(title);
            player.sendMessage(text);
            for (Item it : items) {
                player.sendMessage(it.text());
            }
            Component line = Component.empty();
            for (Button b : buttons) {
                line = line.append(messages.get(player, b.key() + "-chat")
                        .clickEvent(ClickEvent.callback(a -> {
                            if (a instanceof Player p) {
                                p.getScheduler().run(plugin, t -> b.onClick().accept(p), null);
                            }
                        }, CLICKS))).append(Component.text("  "));
            }
            player.sendMessage(line);
            return;
        }
        List<DialogBody> body = new ArrayList<>();
        if (card >= 0 && hasPack.test(player)) {
            body.add(DialogBody.plainMessage(ClaimCards.card(card), TEXT_WIDTH));
        }
        body.add(DialogBody.plainMessage(text, TEXT_WIDTH));
        for (Item item : items) {
            body.add(DialogBody.item(item.stack())
                    .description(DialogBody.plainMessage(item.text(), TEXT_WIDTH - 40))
                    .showDecorations(false).showTooltip(false).build());
        }
        List<ActionButton> actions = new ArrayList<>();
        for (Button b : buttons) {
            actions.add(button(player, b));
        }
        DialogBase base = DialogBase.builder(title)
                .canCloseWithEscape(true)
                .pause(false)
                // NONE: a lost answer can never leave the player on "Waiting for Server"
                .afterAction(DialogBase.DialogAfterAction.NONE)
                .body(body)
                .build();
        Dialog dialog = Dialog.create(f -> f.empty().base(base)
                .type(DialogType.multiAction(actions).columns(Math.min(2, Math.max(1, actions.size()))).build()));
        player.showDialog(dialog);
    }

    /**
     * Tick boxes, one per option, {@code preselected} first ones ticked; the confirm button hands back the ticked indexes.
     * Bedrock players get the preselection directly with a Confirm / Cancel line.
     */
    void choose(Player player, Component title, Component text, List<Component> options, int preselected,
            Consumer<List<Integer>> onConfirm, Runnable onCancel) {
        if (!dialogs(player)) {
            List<Integer> pre = new ArrayList<>();
            for (int i = 0; i < Math.min(preselected, options.size()); i++) {
                pre.add(i);
            }
            show(player, title, text, List.of(), List.of(
                    new Button("dialog.confirm", p -> onConfirm.accept(pre)),
                    new Button("dialog.cancel", p -> onCancel.run())));
            return;
        }
        List<DialogInput> inputs = new ArrayList<>();
        for (int i = 0; i < options.size(); i++) {
            inputs.add(DialogInput.bool("c" + i, options.get(i)).initial(i < preselected).build());
        }
        ActionButton confirm = ActionButton.builder(messages.get(player, "dialog.confirm")).width(BUTTON_WIDTH)
                .action(DialogAction.customClick((response, audience) -> {
                    List<Integer> picked = new ArrayList<>();
                    for (int i = 0; i < options.size(); i++) {
                        Boolean v = response.getBoolean("c" + i);
                        if (v != null && v) {
                            picked.add(i);
                        }
                    }
                    if (audience instanceof Player p) {
                        p.getScheduler().run(plugin, t -> onConfirm.accept(picked), null);
                    }
                }, CLICKS)).build();
        ActionButton cancel = button(player, new Button("dialog.cancel", p -> onCancel.run()));
        DialogBase base = DialogBase.builder(title)
                .canCloseWithEscape(true)
                .pause(false)
                .afterAction(DialogBase.DialogAfterAction.NONE)
                .body(List.of(DialogBody.plainMessage(text, TEXT_WIDTH)))
                .inputs(inputs)
                .build();
        player.showDialog(Dialog.create(f -> f.empty().base(base)
                .type(DialogType.multiAction(List.of(confirm, cancel)).columns(2).build())));
    }

    Component text(Player p, String key, TagResolver... r) {
        return messages.get(p, key, r);
    }
}
