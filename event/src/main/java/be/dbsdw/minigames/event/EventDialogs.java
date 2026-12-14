package be.dbsdw.minigames.event;

import be.dbsdw.minigames.core.pack.PackItems;
import be.dbsdw.minigames.lang.LangMessages;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/**
 * The event's dialogs: join (not queued), the queue screen (players ready, a motivating line, range, warm-up and tips
 * buttons), the welcome screen after joining, the tips and the vote with two cards. Built like the paintball
 * tutorial's dialogs. Texts are rendered for the player. A click closes the dialog and is answered on the main thread;
 * what it does is up to the {@link Actions}, which check the state again, because the event may have moved on.
 */
final class EventDialogs {
    private static final int TEXT_WIDTH = 240;
    private static final int BUTTON_WIDTH = 150;
    private static final ClickCallback.Options CLICKS = ClickCallback.Options.builder()
            .uses(ClickCallback.UNLIMITED_USES).lifetime(Duration.ofMinutes(30)).build();
    /** The paintball pack's models for the vote cards: the gun for team deathmatch, the flag for capture the flag. */
    private static final String GUN_MODEL = "dbsdw:gun";
    private static final String FLAG_MODEL = "dbsdw:flag";
    private static final int RED = 0xFF3B30;
    private static final int BLUE = 0x2F7BFF;
    /**
     * The map pictures in the minigames pack (tools/pack_src/event_maps.py): Maanwoud from U+E400, Kristaldiep from
     * U+E410, 8 strips each, top first; a space is the gap between them.
     */
    private static final Key MAPS_FONT = Key.key("dbsdw", "event");
    private static final char MAANWOUD_PICTURE = '\uE400';
    private static final char KRISTALDIEP_PICTURE = '\uE410';
    private static final int PICTURE_STRIPS = 8;
    /** Tips on the tips screen: keys dialog.tips.1 to dialog.tips.TIPS. */
    static final int TIPS = 6;

    /** What the buttons do. Each is called on the main thread with an online player. */
    interface Actions {
        void join(Player player);

        void leave(Player player);

        void survival(Player player);

        void range(Player player);

        /** Into the warm-up, or out of it when in it. */
        void warmup(Player player);

        void tips(Player player);

        /** The queue screen again. */
        void queueScreen(Player player);

        void vote(Player player, int option);

        /** Stop watching the round (back to the lobby), or start watching it. */
        void watch(Player player);
    }

    /** What the queue screen shows; the buttons only appear when they can do something. */
    record QueueScreen(String statusKey, TagResolver[] statusResolvers, int place, int total, String motivationKey,
                       int ready, int needed, boolean survivalOpen, boolean range, boolean warmupOpen,
                       boolean inWarmup, boolean watching) {}

    private record Button(String key, Consumer<Player> onClick) {}

    private final Plugin plugin;
    private final LangMessages messages;
    private final Actions actions;
    /** Players told once that /event opens the screen again (main thread only; for this server run). */
    private final Set<UUID> toldReopen = new HashSet<>();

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
        show(player, messages.get(player, "dialog.join.title"), List.of(plain(text)), List.of(
                new Button("dialog.join.button-join", actions::join),
                new Button("dialog.join.button-look", p -> { })));
    }

    /** For a queued player: how many are here, a motivating line, and what to do while waiting. */
    void showQueue(Player player, QueueScreen q) {
        Component text = messages.get(player, "dialog.queue.text",
                Placeholder.component("status", messages.get(player, q.statusKey(), q.statusResolvers())),
                Placeholder.component("progress", progress(q.ready(), q.needed())),
                Placeholder.component("motivation", messages.get(player, q.motivationKey(),
                        Placeholder.unparsed("missing", String.valueOf(Math.max(0, q.needed() - q.ready()))))),
                Placeholder.unparsed("place", String.valueOf(q.place())),
                Placeholder.unparsed("total", String.valueOf(q.total())));
        List<Button> buttons = new ArrayList<>();
        if (q.watching()) {
            buttons.add(new Button("dialog.queue.button-watch-stop", actions::watch));
        }
        if (q.inWarmup()) {
            buttons.add(new Button("dialog.queue.button-warmup-leave", actions::warmup));
        } else if (q.warmupOpen()) {
            buttons.add(new Button("dialog.queue.button-warmup", actions::warmup));
        }
        if (q.range()) {
            buttons.add(new Button("dialog.queue.button-range", actions::range));
        }
        buttons.add(new Button("dialog.queue.button-tips", actions::tips));
        buttons.add(new Button("dialog.queue.button-leave", actions::leave));
        if (q.survivalOpen()) {
            buttons.add(new Button("dialog.queue.button-survival", actions::survival));
        }
        show(player, messages.get(player, "dialog.queue.title"), List.of(plain(text)), buttons);
    }

    /** Once after joining the queue: what the event is. */
    void showWelcome(Player player, TagResolver... resolvers) {
        show(player, messages.get(player, "dialog.welcome.title"),
                List.of(plain(messages.get(player, "dialog.welcome.text", resolvers))), List.of(
                        new Button("dialog.welcome.button-ok", actions::queueScreen),
                        new Button("dialog.welcome.button-tips", actions::tips)));
    }

    /** The paintball tips, for the waiting time. */
    void showTips(Player player, boolean range) {
        List<DialogBody> body = new ArrayList<>();
        body.add(plain(messages.get(player, "dialog.tips.intro")));
        for (int i = 1; i <= TIPS; i++) {
            body.add(plain(messages.get(player, "dialog.tips." + i)));
        }
        List<Button> buttons = new ArrayList<>();
        if (range) {
            buttons.add(new Button("dialog.tips.button-range", actions::range));
        }
        buttons.add(new Button("dialog.tips.button-back", actions::queueScreen));
        show(player, messages.get(player, "dialog.tips.title"), body, buttons);
    }

    /**
     * The vote: two cards (map and mode, with the mode's item) and a button per card. {@code seconds} until it
     * closes. Option 0 is Maanwoud team deathmatch, option 1 Kristaldiep capture the flag.
     */
    void showVote(Player player, long seconds) {
        List<DialogBody> body = new ArrayList<>();
        body.add(plain(messages.get(player, "dialog.vote.text",
                Placeholder.unparsed("seconds", String.valueOf(seconds)))));
        body.add(DialogBody.plainMessage(mapPictures(), TEXT_WIDTH));
        body.add(card(player, PackItems.item(Material.PAPER, GUN_MODEL, RED), "dialog.vote.card-1"));
        body.add(card(player, PackItems.item(Material.PAPER, FLAG_MODEL, BLUE), "dialog.vote.card-2"));
        show(player, messages.get(player, "dialog.vote.title"), body, List.of(
                new Button("dialog.vote.button-1", p -> actions.vote(p, 0)),
                new Button("dialog.vote.button-2", p -> actions.vote(p, 1))));
    }

    private DialogBody card(Player player, ItemStack item, String key) {
        return DialogBody.item(item)
                .description(DialogBody.plainMessage(messages.get(player, key), TEXT_WIDTH - 40))
                .showDecorations(false).showTooltip(false).build();
    }

    /** A bar of 20 marks, green up to the players ready, then the numbers. */
    static Component progress(int ready, int needed) {
        int marks = 20;
        int filled = needed <= 0 ? marks : Math.max(0, Math.min(marks, ready * marks / needed));
        return MiniMessage.miniMessage().deserialize("<#9CC05A>" + "|".repeat(filled) + "</#9CC05A><dark_gray>"
                + "|".repeat(marks - filled) + "</dark_gray> <#FFB52E>" + ready + "/" + needed);
    }

    /**
     * Both map pictures side by side, Maanwoud (option 1) left and Kristaldiep (option 2) right: one line per strip,
     * without the text shadow (which would draw a dark copy of the pictures one pixel off).
     */
    static Component mapPictures() {
        StringBuilder lines = new StringBuilder();
        for (int i = 0; i < PICTURE_STRIPS; i++) {
            if (i > 0) {
                lines.append('\n');
            }
            lines.append((char) (MAANWOUD_PICTURE + i)).append(' ').append((char) (KRISTALDIEP_PICTURE + i));
        }
        return Component.text(lines.toString(), Style.style().font(MAPS_FONT)
                .color(NamedTextColor.WHITE).shadowColor(ShadowColor.none()).build());
    }

    private static DialogBody plain(Component text) {
        return DialogBody.plainMessage(text, TEXT_WIDTH);
    }

    private void show(Player player, Component title, List<DialogBody> body, List<Button> buttons) {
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
        // Close (also Escape): the first time, the player is told how to get the screen back.
        ActionButton exit = ActionButton.builder(messages.get(player, "dialog.close"))
                .tooltip(messages.get(player, "dialog.close-tooltip"))
                .width(BUTTON_WIDTH)
                .action(DialogAction.customClick((response, audience) -> {
                    if (audience instanceof Player p) {
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (p.isOnline() && toldReopen.add(p.getUniqueId())) {
                                p.sendMessage(messages.get(p, "dialog.closed-hint"));
                            }
                        });
                    }
                }, CLICKS))
                .build();
        DialogBase base = DialogBase.builder(title)
                .canCloseWithEscape(true)
                .pause(false)
                .afterAction(DialogBase.DialogAfterAction.CLOSE)
                .body(body)
                .build();
        Dialog dialog = Dialog.create(factory -> factory.empty().base(base)
                .type(DialogType.multiAction(built).exitAction(exit).columns(Math.min(2, Math.max(1, built.size()))).build()));
        player.showDialog(dialog);
    }
}
