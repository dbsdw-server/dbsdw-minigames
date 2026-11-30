package be.dbsdw.minigames.paintball.tutorial;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.core.api.MatchStarter;
import be.dbsdw.minigames.core.api.ModeSpec;
import be.dbsdw.minigames.paintball.PackAssets;
import be.dbsdw.minigames.paintball.PaintballGame;
import be.dbsdw.minigames.paintball.bot.BotLevel;
import be.dbsdw.minigames.paintball.rules.BombSettings;
import be.dbsdw.minigames.paintball.rules.Clock;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * The Verfbom (bomb mode) tutorial: the intro dialog that new players see the first time they meet
 * the mode, the {@code /tutorial} menu, and the guided match against bots.
 *
 * <p>The intro is shown once per player (remembered in their player data): when they are in a room
 * that switches to the bomb mode or join a room playing it, and before the bot picker of
 * {@code /solo}. {@code /tutorial} shows it again whenever they like.
 */
public final class Tutorial {
    /** Raise to show the intro once more to everyone, e.g. after the rules changed a lot. */
    private static final int INTRO_VERSION = 1;
    private static final String[] PAGES = {"what", "attack", "defend", "rounds", "shop"};
    private static final char[] PICTURES = {
        PackAssets.CARD_INTRO, PackAssets.CARD_ATTACK, PackAssets.CARD_DEFEND, PackAssets.CARD_ROUNDS, PackAssets.CARD_SHOP,
    };

    /** The guided match's set-up from config.yml ({@code tutorial:}). */
    public record Guided(BotLevel level, int allies, int enemies) {}

    private final Plugin plugin;
    private final PaintballGame game;
    private final LangMessages messages;
    private final MatchStarter matches;
    private final Predicate<Player> onRange;
    private final Guided guided;
    private final NamespacedKey seenKey;
    private final TutorialDialogs dialogs;

    public Tutorial(Plugin plugin, PaintballGame game, MatchStarter matches, Predicate<Player> onRange, Guided guided) {
        this.plugin = plugin;
        this.game = game;
        this.messages = game.messages();
        this.matches = matches;
        this.onRange = onRange;
        this.guided = guided;
        this.seenKey = new NamespacedKey(plugin, "verfbom_intro");
        this.dialogs = new TutorialDialogs(plugin, messages);
    }

    // --- the intro

    public boolean seenIntro(Player player) {
        Integer seen = player.getPersistentDataContainer().get(seenKey, PersistentDataType.INTEGER);
        return seen != null && seen >= INTRO_VERSION;
    }

    /**
     * Shows the intro if the player has not seen it yet, then runs {@code then} when they close it with
     * the last page's button; runs {@code then} at once if they saw it before. Waits a tick, so it can be
     * called from a menu click.
     */
    public void introIfNew(Player player, Runnable then) {
        if (seenIntro(player)) {
            then.run();
            return;
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline() && !game.players().containsKey(player.getUniqueId())) {
                player.sendMessage(messages.get(player, "tutorial.intro.first-time"));
                intro(player, 0, then);
            }
        });
    }

    /** Page {@code page} (0-based) of the intro; the last page's buttons run {@code then} after closing it. */
    public void intro(Player player, int page, Runnable then) {
        player.getPersistentDataContainer().set(seenKey, PersistentDataType.INTEGER, INTRO_VERSION);
        int last = PAGES.length - 1;
        String key = "tutorial.intro." + PAGES[page];
        TagResolver values = values();
        List<TutorialDialogs.Item> items = switch (PAGES[page]) {
            case "attack" -> List.of(dialogs.item(player, PackAssets.BOMB, "tutorial.intro.item-bomb", values));
            case "defend" -> List.of(dialogs.item(player, PackAssets.DEFUSE_KIT, "tutorial.intro.item-kit", values));
            case "shop" -> List.of(dialogs.item(player, PackAssets.PAINT_GRENADE, "tutorial.intro.item-grenade", values),
                    dialogs.item(player, PackAssets.SMOKE_GRENADE, "tutorial.intro.item-smoke", values));
            default -> List.of();
        };
        List<TutorialDialogs.Button> buttons = new java.util.ArrayList<>();
        if (page > 0) {
            buttons.add(new TutorialDialogs.Button("tutorial.button.back", p -> intro(p, page - 1, then)));
        }
        if (page < last) {
            buttons.add(new TutorialDialogs.Button("tutorial.button.next", p -> {
                p.playSound(p, Sound.ITEM_BOOK_PAGE_TURN, 0.8f, 1.1f);
                intro(p, page + 1, then);
            }));
        } else {
            buttons.add(new TutorialDialogs.Button("tutorial.button.done", p -> {
                p.closeDialog();
                p.playSound(p, Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.4f);
                then.run();
            }));
            buttons.add(new TutorialDialogs.Button("tutorial.button.guided", p -> {
                p.closeDialog();
                startGuided(p);
            }));
        }
        dialogs.show(player, messages.get(player, "tutorial.intro.title", Placeholder.unparsed("page", Integer.toString(page + 1)),
                        Placeholder.unparsed("pages", Integer.toString(PAGES.length))),
                PICTURES[page], messages.get(player, key, values), items, buttons);
    }

    /** The rules' numbers for the texts: seconds to plant, defuse and so on, rounds to win. */
    private TagResolver values() {
        BombSettings s = game.bombSettings();
        return TagResolver.resolver(
                Placeholder.unparsed("plant", Long.toString(Clock.secondsLeft(s.plantTicks()))),
                Placeholder.unparsed("fuse", Long.toString(Clock.secondsLeft(s.fuseTicks()))),
                Placeholder.unparsed("defuse", Long.toString(Clock.secondsLeft(s.defuseTicks()))),
                Placeholder.unparsed("kit", Long.toString(Clock.secondsLeft(s.kitDefuseTicks()))),
                Placeholder.unparsed("buy", Long.toString(Clock.secondsLeft(s.buyTicks()))),
                Placeholder.unparsed("round", Long.toString(Clock.secondsLeft(s.roundTicks()))),
                Placeholder.unparsed("win", Integer.toString(s.winRounds())),
                Placeholder.unparsed("max", Integer.toString(s.maxRounds())),
                Placeholder.unparsed("half", Integer.toString(s.half())),
                Placeholder.unparsed("level", Integer.toString(s.unlockLevel())));
    }

    // --- /tutorial

    /** The {@code /tutorial} menu: watch the intro again or play the guided match. */
    public void menu(Player player) {
        dialogs.show(player, messages.get(player, "tutorial.menu.title"), PackAssets.CARD_BOTS,
                messages.get(player, "tutorial.menu.text", values()), List.of(),
                List.of(new TutorialDialogs.Button("tutorial.button.intro", p -> intro(p, 0, () -> { })),
                        new TutorialDialogs.Button("tutorial.button.guided", p -> {
                            p.closeDialog();
                            startGuided(p);
                        })));
    }

    // --- the guided match

    /** Starts the guided match: the player and bot teammates attack first, against bots, a few rounds a side. */
    public void startGuided(Player player) {
        UUID id = player.getUniqueId();
        if (onRange.test(player)) {
            player.sendMessage(messages.get(player, "tutorial.guided.on-range"));
            return;
        }
        if (game.players().containsKey(id) || !matches.available(id)) {
            player.sendMessage(messages.get(player, "tutorial.guided.busy"));
            return;
        }
        ModeSpec mode = game.modes().stream().filter(PaintballGame::isBomb).findFirst().orElseThrow();
        game.prepareGuided(id, guided.level(), List.of(guided.allies(), guided.enemies()));
        MatchStarter.Result result = matches.start(mode, List.of(List.of(id), List.of()));
        if (result != MatchStarter.Result.STARTED) {
            game.prepareGuided(id, null, List.of());
            player.sendMessage(messages.get(player, result == MatchStarter.Result.NO_ARENA
                    ? "tutorial.guided.no-arena" : "tutorial.guided.busy"));
            plugin.getLogger().info("[tutorial] guided match for " + player.getName() + " did not start: " + result);
            return;
        }
        plugin.getLogger().info("[tutorial] " + player.getName() + " started the guided Verfbom match");
    }

    /**
     * The guided match ended: once the player is back in the lobby (after the results), offer what's
     * next. Gives up after a minute.
     */
    public void guidedOver(UUID id) {
        BukkitTask[] task = new BukkitTask[1];
        int[] tries = {0};
        task[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            Player p = Bukkit.getPlayer(id);
            if (p == null || ++tries[0] > 60) {
                task[0].cancel();
                return;
            }
            if (matches.inMatch(id) || game.players().containsKey(id)) {
                return;
            }
            task[0].cancel();
            dialogs.show(p, messages.get(p, "tutorial.done.title"), PackAssets.CARD_ROUNDS,
                    messages.get(p, "tutorial.done.text", values()), List.of(),
                    List.of(new TutorialDialogs.Button("tutorial.button.again", q -> {
                                q.closeDialog();
                                startGuided(q);
                            }),
                            new TutorialDialogs.Button("tutorial.button.close", q -> q.closeDialog())));
            p.playSound(p, Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.6f, 1.2f);
        }, 40, 20);
    }
}
