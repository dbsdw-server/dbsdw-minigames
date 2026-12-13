package be.dbsdw.minigames.core.progress;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.core.api.GameType;
import be.dbsdw.minigames.core.api.GameType.RoomOption;
import be.dbsdw.minigames.core.api.ModeSpec;
import be.dbsdw.minigames.core.progress.UnlockLadder.Entry;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.SkullMeta;

/**
 * Chest menu with the player's levels. Two screens: an overview (the minigames level and one icon per
 * game) and the level road: every level is one tile on a road that snakes through the chest
 * ({@link LevelRoad}), green up to where the player is, their head on the level they are on, and
 * what a level unlocks (a mode, a room option) standing on its own tile. The road has pages and
 * opens on the page with the player's level. The minigames level has a road too, without unlocks.
 */
public final class ProgressMenu implements InventoryHolder {
    private static final int OVERVIEW_SIZE = 36;
    private static final int HEAD_SLOT = 4;
    private static final int OVERVIEW_BACK_SLOT = 27;
    /** Game icons on the overview, row by row: seven to a row in the middle of the chest. */
    private static final int[] SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25};

    private static final int ROAD_SIZE = 54;
    /** The bottom row under the road: back, page arrows, the level and how to earn XP. */
    private static final int NAV_ROW = LevelRoad.ROWS * LevelRoad.COLUMNS;
    private static final int ROAD_BACK_SLOT = NAV_ROW;
    private static final int PREV_SLOT = NAV_ROW + 2;
    private static final int INFO_SLOT = NAV_ROW + 4;
    private static final int NEXT_SLOT = NAV_ROW + 6;
    private static final int EARN_SLOT = NAV_ROW + 8;

    private static final int BAR_WIDTH = 10;
    /** The highest count an item can show; a tile's count is its level. */
    private static final int MAX_COUNT = 99;

    private final ProgressService progress;
    private final Collection<GameType> games;
    private final LangMessages messages;
    private final Player viewer;
    private final Consumer<Player> back;
    private final Inventory inventory;
    private final Map<Integer, Runnable> actions = new HashMap<>();

    /** The overview. */
    private ProgressMenu(ProgressService progress, Collection<GameType> games, LangMessages messages, Player viewer,
                         Consumer<Player> back) {
        this.progress = progress;
        this.games = games;
        this.messages = messages;
        this.viewer = viewer;
        this.back = back;
        this.inventory = Bukkit.createInventory(this, OVERVIEW_SIZE, text("progress.menu.title"));
        fill(0, OVERVIEW_SIZE);
        overview();
    }

    /** One page of a road: a game's, or the minigames level's when {@code game} is null. */
    private ProgressMenu(ProgressService progress, Collection<GameType> games, LangMessages messages, Player viewer,
                         Consumer<Player> back, GameType game, int page) {
        this.progress = progress;
        this.games = games;
        this.messages = messages;
        this.viewer = viewer;
        this.back = back;
        long xp = xp(game);
        int level = progress.curve().levelOf(xp);
        int pages = LevelRoad.pages(progress.curve().maxLevel());
        int shown = page < 0 ? LevelRoad.pageOf(level) : Math.min(page, pages - 1);
        this.inventory = Bukkit.createInventory(this, ROAD_SIZE, text("progress.menu.road.title",
                Placeholder.component("name", game == null ? text("progress.menu.road.account") : game.displayName(messages.lang(viewer))),
                Placeholder.unparsed("page", String.valueOf(shown + 1)),
                Placeholder.unparsed("pages", String.valueOf(pages))));
        fill(NAV_ROW, ROAD_SIZE);
        road(game, xp, shown, pages);
    }

    /**
     * Opens the overview.
     *
     * @param back what the back arrow does (e.g. open the games menu), or null for no back arrow
     */
    public static void open(Player player, ProgressService progress, Collection<GameType> games, LangMessages messages,
                            Consumer<Player> back) {
        player.openInventory(new ProgressMenu(progress, games, messages, player, back).inventory);
        click(player);
    }

    /** A click in the menu (top inventory). */
    public void click(Player player, int slot) {
        Runnable action = actions.get(slot);
        if (action != null) {
            action.run();
        }
    }

    // ---------------------------------------------------------------- overview

    private void overview() {
        long account = xp(null);
        List<Component> headLore = levelLines(account, true);
        headLore.add(Component.empty());
        headLore.add(text("progress.menu.road.click"));
        inventory.setItem(HEAD_SLOT, label(head(), text("progress.menu.account",
                Placeholder.unparsed("level", String.valueOf(progress.curve().levelOf(account)))), headLore));
        actions.put(HEAD_SLOT, () -> openRoad(null, -1));

        int i = 0;
        for (GameType game : games) {
            if (i >= SLOTS.length) {
                break;
            }
            List<Component> lore = levelLines(xp(game), false);
            lore.add(Component.empty());
            lore.add(modesLine(game));
            lore.add(text("progress.menu.click-game"));
            inventory.setItem(SLOTS[i], label(game.iconItem(), game.displayName(messages.lang(viewer)), lore));
            actions.put(SLOTS[i], () -> openRoad(game, -1));
            i++;
        }
        if (back != null) {
            inventory.setItem(OVERVIEW_BACK_SLOT, backIcon());
            actions.put(OVERVIEW_BACK_SLOT, () -> back.accept(viewer));
        }
    }

    // ---------------------------------------------------------------- road

    /** Something a level unlocks: the icon it stands on the road with, and its name. */
    private record Reward(ItemStack icon, Component name) {
    }

    private void road(GameType game, long xp, int page, int pages) {
        int level = progress.curve().levelOf(xp);
        int max = progress.curve().maxLevel();
        Map<Integer, List<Reward>> rewards = game == null ? Map.of() : rewards(game);
        int next = rewards.keySet().stream().filter(l -> l > level).findFirst().orElse(-1);

        int first = LevelRoad.firstLevel(page);
        int last = LevelRoad.lastLevel(page, max);
        for (int l = first; l <= last; l++) {
            inventory.setItem(LevelRoad.slot(l - first),
                    tile(game, l, level, xp, max, rewards.getOrDefault(l, List.of()), l == next));
        }

        inventory.setItem(ROAD_BACK_SLOT, backIcon());
        actions.put(ROAD_BACK_SLOT, () -> ProgressMenu.open(viewer, progress, games, messages, back));
        if (page > 0) {
            inventory.setItem(PREV_SLOT, pageIcon("progress.menu.road.prev", page - 1, max));
            actions.put(PREV_SLOT, () -> openRoad(game, page - 1));
        }
        if (page < pages - 1) {
            inventory.setItem(NEXT_SLOT, pageIcon("progress.menu.road.next", page + 1, max));
            actions.put(NEXT_SLOT, () -> openRoad(game, page + 1));
        }
        inventory.setItem(INFO_SLOT, infoIcon(game, xp, page, level));
        if (LevelRoad.pageOf(level) != page) {
            actions.put(INFO_SLOT, () -> openRoad(game, -1));
        }
        if (game != null) {
            inventory.setItem(EARN_SLOT, earnIcon(game));
        }
    }

    /**
     * One level's tile, with the level as its count: the viewer's head where they are, the first thing
     * the level unlocks, a star at the end of the road, or a stretch of road (green behind the viewer,
     * white ahead, yellow every tenth level).
     */
    private ItemStack tile(GameType game, int tileLevel, int level, long xp, int max, List<Reward> rewards,
                           boolean nextGoal) {
        TagResolver lvl = Placeholder.unparsed("level", String.valueOf(tileLevel));
        long missing = Math.max(0, progress.curve().xpFor(tileLevel) - xp);
        boolean here = tileLevel == level;
        List<Component> lore = new ArrayList<>();
        ItemStack icon;
        Component name;
        List<Reward> listed = rewards;
        if (here) {
            icon = head();
            name = text(tileLevel >= max ? "progress.menu.road.top" : "progress.menu.road.here", lvl);
            lore.addAll(levelLines(xp, game == null));
            if (!rewards.isEmpty()) {
                lore.add(Component.empty());
            }
        } else if (!rewards.isEmpty()) {
            icon = rewards.getFirst().icon().clone();
            name = rewards.getFirst().name();
            lore.add(text("progress.menu.road.reward-level", lvl));
            listed = rewards.subList(1, rewards.size());
        } else if (tileLevel >= max) {
            icon = ItemStack.of(Material.NETHER_STAR);
            name = text("progress.menu.road.top", lvl);
        } else {
            icon = ItemStack.of(tileLevel < level ? Material.LIME_STAINED_GLASS_PANE
                    : tileLevel % 10 == 0 ? Material.YELLOW_STAINED_GLASS_PANE : Material.WHITE_STAINED_GLASS_PANE);
            name = text(tileLevel < level ? "progress.menu.road.done" : "progress.menu.road.todo", lvl);
        }

        for (Reward reward : listed) {
            lore.add(text("progress.menu.road.reward-also", Placeholder.component("name", reward.name())));
        }
        if (!rewards.isEmpty()) {
            TagResolver[] need = {Placeholder.unparsed("need", String.valueOf(tileLevel)),
                    Placeholder.unparsed("missing", String.valueOf(missing)),
                    Placeholder.component("game", game.displayName(messages.lang(viewer)))};
            if (tileLevel <= level) {
                lore.add(text("progress.menu.mode-unlocked", need));
            } else if (nextGoal) {
                lore.add(text("progress.menu.mode-next", need));
                lore.add(text("progress.menu.mode-next-hint", need));
            } else {
                lore.add(text("progress.menu.mode-locked", need));
            }
        } else if (tileLevel < level) {
            lore.add(text("progress.menu.road.done-lore"));
        } else if (tileLevel > level) {
            lore.add(text("progress.menu.road.todo-lore", Placeholder.unparsed("missing", String.valueOf(missing))));
        }

        label(icon, name, lore);
        // Damageable items (tools, weapons) cannot stack, so they show no count.
        boolean stackable = icon.getType().getMaxDurability() == 0
                && !(icon.getItemMeta() instanceof Damageable damageable && damageable.hasMaxDamage());
        icon.editMeta(meta -> {
            if (stackable) {
                meta.setMaxStackSize(MAX_COUNT);
            }
            meta.setEnchantmentGlintOverride(nextGoal ? Boolean.TRUE : null);
        });
        if (stackable) {
            icon.setAmount(Math.min(tileLevel, MAX_COUNT));
        }
        return icon;
    }

    /** Everything a level unlocks in the game, by level: its locked modes and room options. */
    private Map<Integer, List<Reward>> rewards(GameType game) {
        Map<Integer, List<Reward>> byLevel = new TreeMap<>();
        Set<String> options = new HashSet<>();
        for (ModeSpec mode : game.modes()) {
            int need = game.requiredLevel(mode);
            if (need > 1) {
                byLevel.computeIfAbsent(need, l -> new ArrayList<>()).add(new Reward(game.modeIcon(mode),
                        MiniMessage.miniMessage().deserialize(mode.displayName(messages.lang(viewer)))));
            }
            for (RoomOption option : game.roomOptions(mode)) {
                if (option.requiredLevel() > 1 && options.add(option.id())) {
                    byLevel.computeIfAbsent(option.requiredLevel(), l -> new ArrayList<>())
                            .add(new Reward(option.icon(), option.name()));
                }
            }
        }
        return byLevel;
    }

    /** The middle of the bottom row: the level and its bar; a click goes back to the viewer's page. */
    private ItemStack infoIcon(GameType game, long xp, int page, int level) {
        ItemStack icon = game == null ? head() : game.iconItem();
        Component name = game == null
                ? text("progress.menu.account", Placeholder.unparsed("level", String.valueOf(level)))
                : game.displayName(messages.lang(viewer));
        List<Component> lore = levelLines(xp, game == null);
        if (game != null) {
            lore.add(modesLine(game));
        }
        if (LevelRoad.pageOf(level) != page) {
            lore.add(Component.empty());
            lore.add(text("progress.menu.road.jump"));
        }
        return label(icon, name, lore);
    }

    private ItemStack pageIcon(String key, int page, int max) {
        return label(ItemStack.of(Material.ARROW), text(key), List.of(text("progress.menu.road.page-levels",
                Placeholder.unparsed("from", String.valueOf(LevelRoad.firstLevel(page))),
                Placeholder.unparsed("to", String.valueOf(LevelRoad.lastLevel(page, max))))));
    }

    // ---------------------------------------------------------------- items

    /** How many of the game's modes the viewer can play. */
    private Component modesLine(GameType game) {
        List<Entry> ladder = UnlockLadder.build(GameType.roomModes(game), game::requiredLevel, progress.curve(), xp(game));
        long open = UnlockLadder.playable(ladder);
        return text(open == ladder.size() ? "progress.menu.all-open" : "progress.menu.modes-open",
                Placeholder.unparsed("open", String.valueOf(open)),
                Placeholder.unparsed("total", String.valueOf(ladder.size())));
    }

    /** What earns XP in this game: the base, the win bonus, and each stat the game rewards. */
    private ItemStack earnIcon(GameType game) {
        XpRules rules = progress.rules();
        List<Component> lore = new ArrayList<>();
        lore.add(text("progress.menu.earn-base", Placeholder.unparsed("xp", String.valueOf(rules.played()))));
        lore.add(text("progress.menu.earn-result", Placeholder.unparsed("win", String.valueOf(rules.win())),
                Placeholder.unparsed("draw", String.valueOf(rules.draw()))));
        for (String stat : game.stats()) {
            int xp = game.xpPerStat(stat);
            if (xp > 0) {
                lore.add(text("progress.menu.earn-stat", Placeholder.component("stat", game.statName(messages.lang(viewer), stat)),
                        Placeholder.unparsed("xp", String.valueOf(xp))));
            }
        }
        lore.add(Component.empty());
        lore.add(text("progress.menu.earn-min", Placeholder.unparsed("seconds", String.valueOf(rules.minSeconds()))));
        return label(ItemStack.of(Material.EXPERIENCE_BOTTLE), text("progress.menu.earn"), lore);
    }

    /** The level, its progress bar and what is missing for the next level. */
    private List<Component> levelLines(long xp, boolean account) {
        LevelCurve curve = progress.curve();
        int level = curve.levelOf(xp);
        long missing = curve.xpToNext(xp);
        List<Component> lines = new ArrayList<>();
        lines.add(text(account ? "progress.menu.account-level" : "progress.menu.level",
                Placeholder.unparsed("level", String.valueOf(level))));
        lines.add(text("progress.menu.bar", Placeholder.parsed("bar", ProgressBar.mini(curve.fraction(xp), BAR_WIDTH)),
                Placeholder.unparsed("percent", String.valueOf((int) Math.floor(curve.fraction(xp) * 100)))));
        lines.add(missing == 0 ? text("progress.menu.max")
                : text("progress.menu.to-next", Placeholder.unparsed("xp", String.valueOf(xp)),
                        Placeholder.unparsed("missing", String.valueOf(missing)),
                        Placeholder.unparsed("next", String.valueOf(level + 1))));
        return lines;
    }

    /** The viewer's total XP in the game, or their minigames XP when {@code game} is null. */
    private long xp(GameType game) {
        return Math.max(0, progress.xp(viewer.getUniqueId(), game == null ? ProgressService.ACCOUNT : game.id()));
    }

    /** Opens a road page; a negative page opens the one with the viewer's level. */
    private void openRoad(GameType game, int page) {
        viewer.openInventory(new ProgressMenu(progress, games, messages, viewer, back, game, page).inventory);
        click(viewer);
    }

    private ItemStack head() {
        ItemStack head = ItemStack.of(Material.PLAYER_HEAD);
        head.editMeta(SkullMeta.class, meta -> meta.setOwningPlayer(viewer));
        return head;
    }

    private ItemStack backIcon() {
        return label(ItemStack.of(Material.ARROW), text("progress.menu.back"), List.of());
    }

    private static void click(Player player) {
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.3f);
    }

    /** Gray filler panes without a tooltip in slots {@code from} up to {@code to}. */
    private void fill(int from, int to) {
        ItemStack filler = ItemStack.of(Material.GRAY_STAINED_GLASS_PANE);
        filler.editMeta(m -> m.setHideTooltip(true));
        for (int i = from; i < to; i++) {
            inventory.setItem(i, filler);
        }
    }

    private Component text(String key, TagResolver... resolvers) {
        return messages.get(viewer, key, resolvers);
    }

    /** Names the item (over any custom name it had) and replaces its lore. */
    private static ItemStack label(ItemStack icon, Component name, List<Component> lore) {
        icon.editMeta(meta -> {
            meta.customName(null);
            meta.itemName(name);
            meta.lore(lore);
        });
        return icon;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
