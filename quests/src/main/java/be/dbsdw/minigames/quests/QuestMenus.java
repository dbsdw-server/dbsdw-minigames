package be.dbsdw.minigames.quests;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.progress.Numbers;
import be.dbsdw.minigames.progress.Rank;
import be.dbsdw.minigames.survivalcore.Bars;
import be.dbsdw.minigames.survivalcore.Decor;
import be.dbsdw.minigames.survivalcore.Guide;
import be.dbsdw.minigames.survivalcore.Items;
import be.dbsdw.minigames.survivalcore.Menu;
import be.dbsdw.minigames.survivalcore.SurvivalUi;
import be.dbsdw.minigames.survivalcore.UiSound;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

/**
 * The quest menus: the quest book (tiers), a tier's quests, and one quest's details (goals, hand in, pin, claim).
 * Built per viewer on the viewer's thread; with the survival pack they get drawn backgrounds, without it a frame.
 */
final class QuestMenus {
    private static final int[] TIER_SLOTS = {20, 21, 22, 23, 24};
    private static final int[] QUEST_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34};
    /** A goal per row, in column 1; with the pack its wide bar is drawn over columns 2-7 of that row. */
    private static final int[] GOAL_SLOTS = {10, 19, 28, 37};
    /** Glass panes in a row's bar without the pack (columns 2-7). */
    private static final int PANE_BAR = 6;
    private static final TextColor GOLD = TextColor.color(0xD9C78F);

    private final QuestService service;
    private final QuestTracker tracker;
    private final QuestTexts texts;
    private final LangMessages messages;

    QuestMenus(QuestService service, QuestTracker tracker, QuestTexts texts) {
        this.service = service;
        this.tracker = tracker;
        this.texts = texts;
        this.messages = texts.messages();
    }

    // ---- quest book ---------------------------------------------------------------------------------------------

    void openBook(Player player) {
        SurvivalUi ui = SurvivalUi.get();
        Snapshot snapshot = service.snapshot(player);
        QuestBook book = service.book();
        int total = book.storyCount();
        int done = snapshot.totalComplete();
        Menu menu = new Menu(6, ui.title(player, SurvivalUi.Background.QUESTS, messages.get(player, "menu.book.title"),
                total == 0 ? 0 : (double) done / total, GOLD));

        List<Component> headLore = new ArrayList<>();
        headLore.add(messages.get(player, "menu.book.level", texts.tierTag(player, snapshot.level())));
        headLore.add(messages.get(player, "menu.book.done", count("done", done), count("total", total)));
        headLore.add(bar(player, ui, total == 0 ? 0 : (double) done / total, 20, GOLD));
        ItemStack head = Items.item(Material.PLAYER_HEAD, messages.get(player, "menu.book.head",
                Placeholder.unparsed("player", player.getName())), headLore);
        head.editMeta(SkullMeta.class, meta -> meta.setOwningPlayer(player));
        menu.set(4, head);

        for (Rank tier : Rank.values()) {
            menu.button(TIER_SLOTS[tier.ordinal()], tierItem(player, ui, snapshot, book, tier), e -> {
                if (snapshot.open(tier)) {
                    openTier(player, tier);
                } else {
                    ui.play(player, UiSound.DENY);
                }
            });
        }

        List<Quest> ready = snapshot.ready();
        ItemStack claimAll = Items.item(ready.isEmpty() ? Material.CHEST : Material.ENDER_CHEST,
                messages.get(player, ready.isEmpty() ? "menu.book.none-ready" : "menu.book.claim-all", count("count", ready.size())),
                ready.isEmpty() ? List.of() : List.of(messages.get(player, "menu.book.claim-all-hint")));
        menu.button(31, ready.isEmpty() ? claimAll : Items.glow(ui.icon(player, claimAll, "quest_claim")), e -> {
            int claimed = 0;
            for (Quest quest : ready) {
                if (service.claim(player, quest)) {
                    claimed++;
                    rewardMessage(player, quest);
                }
            }
            ui.play(player, claimed > 0 ? UiSound.CLAIM : UiSound.DENY);
            openBook(player);
        });

        menu.button(29, periodButton(player, ui, snapshot, Quest.Pool.DAILY), e -> openPeriodic(player, Quest.Pool.DAILY));
        menu.button(33, periodButton(player, ui, snapshot, Quest.Pool.WEEKLY), e -> openPeriodic(player, Quest.Pool.WEEKLY));

        Quest pinned = book.quest(service.progress(player).pinned());
        if (pinned != null && snapshot.state(pinned) != Snapshot.State.CLAIMED) {
            menu.button(39, Items.item(Material.COMPASS, messages.get(player, "menu.book.pinned", texts.questTag(player, pinned)),
                    List.of(bar(player, ui, snapshot.fraction(pinned), 20, QuestTexts.color(pinned.tier())))), e -> openQuest(player, pinned));
        } else {
            menu.set(39, Items.item(Material.COMPASS, messages.get(player, "menu.book.no-pin"),
                    List.of(messages.get(player, "menu.book.no-pin-hint"))));
        }
        menu.button(41, Items.item(Material.BOOK, messages.get(player, "menu.book.profile")), e -> player.performCommand("profile"));
        menu.button(49, Items.item(Material.OAK_DOOR, messages.get(player, "menu.close")), e -> player.closeInventory());
        finish(player, ui, menu);
    }

    private ItemStack tierItem(Player player, SurvivalUi ui, Snapshot snapshot, QuestBook book, Rank tier) {
        List<Quest> quests = book.tier(tier);
        int complete = snapshot.complete(tier);
        List<Component> lore = new ArrayList<>();
        lore.add(messages.get(player, "menu.tier.done", count("done", complete), count("total", quests.size())));
        lore.add(bar(player, ui, quests.isEmpty() ? 0 : (double) complete / quests.size(), 14, QuestTexts.color(tier)));
        lore.add(Component.empty());
        Material icon = Material.matchMaterial(tier.icon());
        if (snapshot.open(tier)) {
            long ready = quests.stream().filter(q -> snapshot.state(q) == Snapshot.State.READY).count();
            if (ready > 0) {
                lore.add(messages.get(player, "menu.tier.ready", count("count", ready)));
            }
            lore.add(messages.get(player, "menu.tier.open-hint"));
        } else {
            Rank previous = tier.previous();
            lore.add(messages.get(player, "menu.tier.locked"));
            lore.add(messages.get(player, "menu.tier.unlock-rank", texts.tierTag(player, tier)));
            if (previous != null) {
                int missing = Math.max(0, service.book().needed(tier) - snapshot.complete(previous));
                lore.add(messages.get(player, "menu.tier.unlock-quests", count("count", missing), texts.tierTag(player, previous)));
            }
            icon = Material.GRAY_DYE;
        }
        ItemStack item = Items.item(icon == null ? Material.BOOK : icon,
                Component.text(texts.tierName(player, tier)).color(snapshot.open(tier) ? QuestTexts.color(tier) : TextColor.color(0x777777)), lore);
        return snapshot.open(tier) ? ui.icon(player, item, "tier_" + tier.key()) : item;
    }

    // ---- one tier -----------------------------------------------------------------------------------------------

    void openTier(Player player, Rank tier) {
        openTier(player, tier, 0, null);
    }

    /** A tier's story quests, ready ones first and claimed ones last, 21 per page, optionally of one theme. */
    void openTier(Player player, Rank tier, int page, String theme) {
        SurvivalUi ui = SurvivalUi.get();
        Snapshot snapshot = service.snapshot(player);
        List<Quest> all = service.book().tier(tier);
        List<String> themes = all.stream().map(Quest::theme).distinct().sorted().toList();
        List<Quest> quests = new ArrayList<>(all.stream().filter(q -> theme == null || q.theme().equals(theme)).toList());
        quests.sort(java.util.Comparator.comparingInt(q -> order(snapshot.state(q))));
        int pages = Math.max(1, (quests.size() + QUEST_SLOTS.length - 1) / QUEST_SLOTS.length);
        int current = Math.max(0, Math.min(page, pages - 1));
        Menu menu = new Menu(6, ui.title(player, SurvivalUi.Background.QUEST_TIER,
                messages.get(player, "menu.tier.title", Placeholder.unparsed("tier", texts.tierName(player, tier))),
                all.isEmpty() ? 0 : (double) snapshot.complete(tier) / all.size(), QuestTexts.color(tier)));
        String pinned = service.progress(player).pinned();
        int from = current * QUEST_SLOTS.length;
        for (int i = 0; i < QUEST_SLOTS.length && from + i < quests.size(); i++) {
            Quest quest = quests.get(from + i);
            menu.button(QUEST_SLOTS[i], questItem(player, ui, snapshot, quest, quest.id().equals(pinned), true), e -> openQuest(player, quest));
        }
        if (current > 0) {
            menu.button(45, Items.item(Material.ARROW, messages.get(player, "menu.page.previous", count("page", current), count("pages", pages))),
                    e -> openTier(player, tier, current - 1, theme));
        }
        if (current < pages - 1) {
            menu.button(53, Items.item(Material.ARROW, messages.get(player, "menu.page.next", count("page", current + 2), count("pages", pages))),
                    e -> openTier(player, tier, current + 1, theme));
        }
        if (themes.size() > 1) {
            List<Component> lore = new ArrayList<>();
            lore.add(themeLine(player, null, theme == null));
            for (String t : themes) {
                lore.add(themeLine(player, t, t.equals(theme)));
            }
            lore.add(Component.empty());
            lore.add(messages.get(player, "menu.theme.hint"));
            menu.button(47, Items.item(Material.HOPPER, messages.get(player, "menu.theme.title"), lore), e -> {
                int index = theme == null ? -1 : themes.indexOf(theme);
                int next = e.isRightClick() ? index - 1 : index + 1;
                String chosen = next < 0 ? (next == -1 ? null : themes.get(themes.size() - 1)) : next >= themes.size() ? null : themes.get(next);
                ui.play(player, UiSound.CLICK);
                openTier(player, tier, 0, chosen);
            });
        }
        menu.button(49, Items.item(Material.OAK_DOOR, messages.get(player, "menu.back")), e -> openBook(player));
        ui.play(player, UiSound.PAGE);
        finish(player, ui, menu);
    }

    private static int order(Snapshot.State state) {
        return switch (state) {
            case READY -> 0;
            case ACTIVE -> 1;
            case LOCKED -> 2;
            case CLAIMED -> 3;
        };
    }

    private Component themeLine(Player player, String theme, boolean chosen) {
        Component name = theme == null ? messages.get(player, "menu.theme.all") : themeName(player, theme);
        return messages.get(player, chosen ? "menu.theme.chosen" : "menu.theme.other", Placeholder.component("theme", name));
    }

    Component themeName(Player player, String theme) {
        return messages.get(player, "theme." + theme);
    }

    // ---- daily and weekly ---------------------------------------------------------------------------------------

    private ItemStack periodButton(Player player, SurvivalUi ui, Snapshot snapshot, Quest.Pool pool) {
        List<Quest> quests = snapshot.periodic(pool);
        long done = quests.stream().filter(q -> snapshot.state(q) == Snapshot.State.CLAIMED).count();
        long ready = quests.stream().filter(q -> snapshot.state(q) == Snapshot.State.READY).count();
        String key = pool.name().toLowerCase(Locale.ROOT);
        List<Component> lore = new ArrayList<>();
        lore.add(messages.get(player, "menu.period.done", count("done", done), count("total", quests.size())));
        lore.add(bar(player, ui, quests.isEmpty() ? 0 : (double) done / quests.size(), 14, GOLD));
        lore.add(messages.get(player, "menu.period.resets", Placeholder.unparsed("time", Periods.format(Periods.left(pool, service.now())))));
        if (pool == Quest.Pool.DAILY) {
            lore.add(messages.get(player, "menu.period.streak", count("streak", service.progress(player).streak()),
                    count("every", service.streakEvery())));
        }
        if (ready > 0) {
            lore.add(messages.get(player, "menu.tier.ready", count("count", ready)));
        }
        lore.add(Component.empty());
        lore.add(messages.get(player, "menu.tier.open-hint"));
        ItemStack item = Items.item(pool == Quest.Pool.DAILY ? Material.SUNFLOWER : Material.CLOCK,
                messages.get(player, "menu.period." + key), lore);
        item = ui.icon(player, item, "quest_" + key);
        return ready > 0 ? Items.glow(item) : item;
    }

    /**
     * Today's (or this week's) quests, one per row like the goals in the quest detail: the quest in column 1 and its
     * progress as a wide bar beside it (drawn with the pack, glass panes without).
     */
    void openPeriodic(Player player, Quest.Pool pool) {
        Guide.milestone(player, Guide.QUEST_PERIODIC);
        SurvivalUi ui = SurvivalUi.get();
        Snapshot snapshot = service.snapshot(player);
        String key = pool.name().toLowerCase(Locale.ROOT);
        List<Quest> quests = snapshot.periodic(pool);
        List<Quest> shown = quests.subList(0, Math.min(quests.size(), GOAL_SLOTS.length));
        long claimed = quests.stream().filter(q -> snapshot.state(q) == Snapshot.State.CLAIMED).count();
        List<SurvivalUi.GoalBar> bars = new ArrayList<>();
        for (Quest quest : shown) {
            bars.add(new SurvivalUi.GoalBar(snapshot.fraction(quest), rowColor(snapshot, quest)));
        }
        Menu menu = new Menu(6, ui.title(player, SurvivalUi.Background.QUEST_PERIODIC, messages.get(player, "menu.period." + key + "-title"),
                quests.isEmpty() ? 0 : (double) claimed / quests.size(), GOLD, bars));
        menu.set(4, periodButton(player, ui, snapshot, pool));
        String pinned = service.progress(player).pinned();
        if (quests.isEmpty()) {
            menu.set(22, Items.item(Material.BARRIER, messages.get(player, "menu.period.none")));
        }
        boolean pack = ui.hasPack(player);
        for (int i = 0; i < shown.size(); i++) {
            Quest quest = shown.get(i);
            int slot = GOAL_SLOTS[i];
            menu.button(slot, questItem(player, ui, snapshot, quest, quest.id().equals(pinned), false), e -> openQuest(player, quest));
            if (!pack) {
                Snapshot.State state = snapshot.state(quest);
                paneBar(menu, slot + 1, snapshot.fraction(quest),
                        state == Snapshot.State.READY || state == Snapshot.State.CLAIMED, () -> openQuest(player, quest));
            }
        }
        menu.button(49, Items.item(Material.OAK_DOOR, messages.get(player, "menu.back")), e -> openBook(player));
        ui.play(player, UiSound.PAGE);
        finish(player, ui, menu);
    }

    /** Bar colour of a quest row: green once ready or claimed, else the quest's tier colour. */
    private static TextColor rowColor(Snapshot snapshot, Quest quest) {
        Snapshot.State state = snapshot.state(quest);
        return state == Snapshot.State.READY || state == Snapshot.State.CLAIMED ? TextColor.color(0x8FCB6B)
                : QuestTexts.color(quest.tier());
    }

    /** Without the pack: the row's bar as six glass panes from {@code first} on (columns 2-7), with the percentage. */
    private static void paneBar(Menu menu, int first, double fraction, boolean done, Runnable open) {
        int filled = done ? PANE_BAR : Bars.filled(fraction, PANE_BAR);
        Component name = Component.text(Bars.percent(fraction) + "%", done ? NamedTextColor.GREEN : NamedTextColor.YELLOW);
        for (int i = 0; i < PANE_BAR; i++) {
            Material pane = i >= filled ? Material.GRAY_STAINED_GLASS_PANE
                    : done ? Material.LIME_STAINED_GLASS_PANE : Material.YELLOW_STAINED_GLASS_PANE;
            menu.button(first + i, Items.item(pane, name), e -> open.run());
        }
    }

    /** A quest's button; with {@code iconBar} its progress shows as the icon's durability bar (not where a wide bar sits beside it). */
    private ItemStack questItem(Player player, SurvivalUi ui, Snapshot snapshot, Quest quest, boolean pinned, boolean iconBar) {
        Snapshot.State state = snapshot.state(quest);
        List<Component> lore = new ArrayList<>();
        if (!quest.description().isEmpty()) {
            lore.add(texts.text(player, quest.description()).colorIfAbsent(TextColor.color(0xAAAAAA)));
            lore.add(Component.empty());
        }
        for (int i = 0; i < quest.goals().size(); i++) {
            Goal goal = quest.goals().get(i);
            lore.add(goalLine(player, ui, goal, snapshot.goal(quest, i)));
        }
        lore.add(Component.empty());
        lore.addAll(rewardLines(player, quest.reward()));
        lore.add(Component.empty());
        if (pinned) {
            lore.add(messages.get(player, "menu.quest.pinned"));
        }
        lore.add(messages.get(player, "menu.quest.state." + state.name().toLowerCase(Locale.ROOT)));
        Material icon = Material.matchMaterial(quest.icon());
        ItemStack item = Items.item(icon == null ? Material.PAPER : icon, texts.name(player, quest), lore);
        if (state == Snapshot.State.READY || state == Snapshot.State.CLAIMED) {
            return Items.glow(item);
        }
        return iconBar ? Items.progress(item, snapshot.fraction(quest)) : item;
    }

    private Component goalLine(Player player, SurvivalUi ui, Goal goal, long value) {
        boolean done = value >= goal.amount();
        return messages.get(player, done ? "menu.goal.line-done" : "menu.goal.line",
                Placeholder.component("goal", texts.text(player, goal.text())),
                Placeholder.component("bar", bar(player, ui, (double) value / goal.amount(), 10, done ? TextColor.color(0x8FCB6B) : GOLD)),
                Placeholder.unparsed("have", Numbers.format(value)),
                Placeholder.unparsed("need", Numbers.format(goal.amount())));
    }

    private List<Component> rewardLines(Player player, Reward reward) {
        List<Component> lines = new ArrayList<>();
        lines.add(messages.get(player, "menu.reward.header"));
        if (reward.money() > 0) {
            lines.add(messages.get(player, "menu.reward.money", Placeholder.unparsed("amount", Numbers.format(reward.money()))));
        }
        for (Reward.Item item : reward.items()) {
            Material material = Material.matchMaterial(item.material());
            if (material != null) {
                lines.add(messages.get(player, "menu.reward.item", count("amount", item.amount()),
                        Placeholder.component("item", Component.translatable(material))));
            }
        }
        for (Reward.Perk perk : reward.perks()) {
            lines.add(messages.get(player, "menu.reward.perk", Placeholder.component("perk", texts.text(player, perk.name()))));
        }
        return lines;
    }

    // ---- one quest ----------------------------------------------------------------------------------------------

    void openQuest(Player player, Quest quest) {
        SurvivalUi ui = SurvivalUi.get();
        Snapshot snapshot = service.snapshot(player);
        Snapshot.State state = snapshot.state(quest);
        PlayerProgress data = service.progress(player);
        Menu menu = new Menu(6, ui.title(player, SurvivalUi.Background.QUEST_DETAIL, texts.text(player, quest.name()),
                snapshot.fraction(quest), QuestTexts.color(quest.tier()), goalBars(snapshot, quest)));

        List<Component> summary = new ArrayList<>();
        if (!quest.description().isEmpty()) {
            summary.add(texts.text(player, quest.description()).colorIfAbsent(TextColor.color(0xAAAAAA)));
        }
        summary.add(messages.get(player, "menu.quest.tier", texts.tierTag(player, quest.tier())));
        summary.add(messages.get(player, "menu.quest.theme", Placeholder.component("theme", themeName(player, quest.theme()))));
        if (quest.periodic()) {
            summary.add(messages.get(player, "menu.period.resets", Placeholder.unparsed("time", Periods.format(Periods.left(quest.pool(), service.now())))));
        }
        summary.add(bar(player, ui, snapshot.fraction(quest), 20, QuestTexts.color(quest.tier()))
                .append(Component.text(" " + Bars.percent(snapshot.fraction(quest)) + "%")));
        Material icon = Material.matchMaterial(quest.icon());
        menu.set(4, Items.item(icon == null ? Material.PAPER : icon, texts.name(player, quest), summary));

        int[] slots = GOAL_SLOTS;
        for (int i = 0; i < quest.goals().size() && i < slots.length; i++) {
            Goal goal = quest.goals().get(i);
            long value = snapshot.goal(quest, i);
            ItemStack item = goalItem(player, ui, goal, value, state);
            if (goal.kind() == Goal.Kind.DELIVER && state == Snapshot.State.ACTIVE && value < goal.amount()) {
                menu.button(slots[i], item, e -> {
                    int taken = service.deliver(player, quest, goal);
                    if (taken > 0) {
                        ui.play(player, UiSound.DELIVER);
                        Material material = Material.matchMaterial(goal.subject());
                        player.sendMessage(messages.get(player, "menu.goal.delivered", count("count", taken),
                                Placeholder.component("item", material == null ? Component.text(goal.subject()) : Component.translatable(material))));
                        tracker.check(player);
                    } else {
                        ui.play(player, UiSound.DENY);
                    }
                    openQuest(player, quest);
                });
            } else {
                menu.set(slots[i], item);
            }
        }

        boolean isPinned = quest.id().equals(data.pinned());
        if (state == Snapshot.State.ACTIVE || state == Snapshot.State.READY) {
            menu.button(47, Items.item(isPinned ? Material.ENDER_EYE : Material.ENDER_PEARL,
                    messages.get(player, isPinned ? "menu.quest.unpin" : "menu.quest.pin"),
                    List.of(messages.get(player, "menu.quest.pin-hint"))), e -> {
                data.pin(isPinned ? null : quest.id());
                ui.play(player, UiSound.CLICK);
                if (!isPinned) {
                    Guide.milestone(player, Guide.QUEST_TRACK);
                }
                tracker.refresh(player);
                openQuest(player, quest);
            });
        }
        menu.set(49, Items.item(Material.CHEST, messages.get(player, "menu.reward.title"), rewardLines(player, quest.reward())));
        menu.button(51, claimItem(player, ui, state), e -> {
            if (service.claim(player, quest)) {
                ui.play(player, UiSound.CLAIM);
                rewardMessage(player, quest);
                Guide.milestone(player, Guide.QUEST_CLAIM);
                tracker.check(player);
            } else {
                ui.play(player, UiSound.DENY);
            }
            openQuest(player, quest);
        });
        menu.button(45, Items.item(Material.OAK_DOOR, messages.get(player, "menu.back")), e -> {
            if (quest.periodic()) {
                openPeriodic(player, quest.pool());
            } else {
                openTier(player, quest.tier());
            }
        });
        ui.play(player, UiSound.PAGE);
        finish(player, ui, menu);
    }

    private ItemStack goalItem(Player player, SurvivalUi ui, Goal goal, long value, Snapshot.State state) {
        boolean done = value >= goal.amount();
        List<Component> lore = new ArrayList<>();
        lore.add(bar(player, ui, (double) value / goal.amount(), 20, done ? TextColor.color(0x8FCB6B) : GOLD));
        lore.add(messages.get(player, "menu.goal.count", Placeholder.unparsed("have", Numbers.format(value)),
                Placeholder.unparsed("need", Numbers.format(goal.amount()))));
        lore.add(Component.empty());
        if (done) {
            lore.add(messages.get(player, "menu.goal.done"));
        } else if (goal.kind() == Goal.Kind.DELIVER) {
            Material material = Material.matchMaterial(goal.subject());
            int carried = material == null ? 0 : QuestService.plainCount(player, material);
            lore.add(messages.get(player, "menu.goal.carrying", count("count", carried)));
            lore.add(messages.get(player, state == Snapshot.State.ACTIVE ? "menu.goal.deliver-hint" : "menu.goal.locked"));
        } else {
            lore.add(messages.get(player, goal.kind() == Goal.Kind.ADVANCEMENT ? "menu.goal.advancement-hint" : "menu.goal.stat-hint"));
        }
        ItemStack item = Items.item(goalIcon(goal, done), texts.text(player, goal.text()).colorIfAbsent(done ? TextColor.color(0x8FCB6B) : GOLD), lore);
        return done ? Items.glow(item) : item;
    }

    /** The goal's own material when it has one (ore, crop, delivered item), else an icon for its kind. */
    static Material goalIcon(Goal goal, boolean done) {
        if (goal.kind() == Goal.Kind.ADVANCEMENT) {
            return done ? Material.ENCHANTED_BOOK : Material.KNOWLEDGE_BOOK;
        }
        String subject = goal.subject();
        if (subject != null) {
            Material material = Material.matchMaterial(subject);
            if (material != null && material.isItem()) {
                return material;
            }
            Material egg = Material.matchMaterial(subject + "_SPAWN_EGG");
            if (egg != null) {
                return egg;
            }
        }
        String stat = goal.stat() == null ? "" : goal.stat();
        if (stat.endsWith("_ONE_CM")) {
            return Material.LEATHER_BOOTS;
        }
        if (stat.equals("PLAY_ONE_MINUTE")) {
            return Material.CLOCK;
        }
        if (stat.contains("KILL")) {
            return Material.IRON_SWORD;
        }
        return Material.PAPER;
    }

    private ItemStack claimItem(Player player, SurvivalUi ui, Snapshot.State state) {
        return switch (state) {
            case READY -> Items.glow(ui.icon(player, Items.item(Material.LIME_DYE, messages.get(player, "menu.claim.ready"),
                    List.of(messages.get(player, "menu.claim.ready-hint"))), "quest_claim"));
            case CLAIMED -> Items.item(Material.LIME_STAINED_GLASS, messages.get(player, "menu.claim.claimed"));
            default -> Items.item(Material.GRAY_DYE, messages.get(player, "menu.claim.not-yet"));
        };
    }

    // ---- shared -------------------------------------------------------------------------------------------------

    /** One wide bar per goal (pack): the tier colour, green once the goal is done. */
    private static List<SurvivalUi.GoalBar> goalBars(Snapshot snapshot, Quest quest) {
        List<SurvivalUi.GoalBar> bars = new ArrayList<>();
        for (int i = 0; i < quest.goals().size(); i++) {
            long amount = quest.goals().get(i).amount();
            long value = snapshot.goal(quest, i);
            bars.add(new SurvivalUi.GoalBar((double) value / amount, value >= amount ? TextColor.color(0x8FCB6B) : QuestTexts.color(quest.tier())));
        }
        return bars;
    }

    private void rewardMessage(Player player, Quest quest) {
        player.sendMessage(messages.get(player, "menu.claim.chat", texts.questTag(player, quest)));
    }

    private static Component bar(Player player, SurvivalUi ui, double fraction, int segments, TextColor color) {
        return ui.bar(player, fraction, segments, color);
    }

    private static TagResolver count(String name, long value) {
        return Placeholder.unparsed(name, Numbers.format(value));
    }

    private static void finish(Player player, SurvivalUi ui, Menu menu) {
        if (!ui.hasPack(player)) {
            Decor.border(menu);
        }
        menu.open(player);
    }
}
