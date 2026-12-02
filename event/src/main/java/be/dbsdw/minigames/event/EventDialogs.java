package be.dbsdw.minigames.event;

import be.dbsdw.minigames.lang.LangMessages;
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
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * The two dialogs of the event: one for a player who is not queued (join, or look around) and one for a queued
 * player (leave, or back to survival once it is open). Built like the paintball tutorial's dialogs, without a
 * picture. Texts are rendered for the player. A click closes the dialog and is answered on the main thread; what
 * it does is up to the {@link Actions}, which check the state again, because the event may have moved on.
 */
final class EventDialogs {
    private static final int TEXT_WIDTH = 220;
    private static final int BUTTON_WIDTH = 150;
    private static final ClickCallback.Options CLICKS = ClickCallback.Options.builder()
            .uses(ClickCallback.UNLIMITED_USES).lifetime(Duration.ofMinutes(30)).build();

    /** What the buttons do. Each is called on the main thread with an online player. */
    interface Actions {
        void join(Player player);

        void leave(Player player);

        void survival(Player player);
    }

    private record Button(String key, Consumer<Player> onClick) {}

    private final Plugin plugin;
    private final LangMessages messages;
    private final Actions actions;

    EventDialogs(Plugin plugin, LangMessages messages, Actions actions) {
        this.plugin = plugin;
        this.messages = messages;
        this.actions = actions;
    }

    /**
     * For a player who is not in the queue; {@code status} is one line about where the event stands. The text under
     * it depends on whether survival is open already.
     */
    void showJoin(Player player, boolean survivalOpen, String statusKey, TagResolver... statusResolvers) {
        Component text = messages.get(player, survivalOpen ? "dialog.join.text-open" : "dialog.join.text",
                Placeholder.component("status", messages.get(player, statusKey, statusResolvers)));
        show(player, messages.get(player, "dialog.join.title"), text, List.of(
                new Button("dialog.join.button-join", actions::join),
                new Button("dialog.join.button-look", p -> { })));
    }

    /** For a queued player; the survival button is only there when survival is open. */
    void showQueue(Player player, int place, int total, boolean survivalOpen, String statusKey,
                   TagResolver... statusResolvers) {
        Component text = messages.get(player, "dialog.queue.text",
                Placeholder.component("status", messages.get(player, statusKey, statusResolvers)),
                Placeholder.unparsed("place", String.valueOf(place)),
                Placeholder.unparsed("total", String.valueOf(total)));
        List<Button> buttons = new ArrayList<>();
        buttons.add(new Button("dialog.queue.button-leave", actions::leave));
        if (survivalOpen) {
            buttons.add(new Button("dialog.queue.button-survival", actions::survival));
        }
        show(player, messages.get(player, "dialog.queue.title"), text, buttons);
    }

    private void show(Player player, Component title, Component text, List<Button> buttons) {
        List<ActionButton> built = new ArrayList<>();
        for (Button b : buttons) {
            built.add(ActionButton.builder(messages.get(player, b.key()))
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
                .afterAction(DialogBase.DialogAfterAction.CLOSE)
                .body(List.of(DialogBody.plainMessage(text, TEXT_WIDTH)))
                .build();
        Dialog dialog = Dialog.create(factory -> factory.empty().base(base)
                .type(DialogType.multiAction(built).columns(Math.min(2, Math.max(1, built.size()))).build()));
        player.showDialog(dialog);
    }
}
