package be.dbsdw.minigames.progress;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.survivalcore.Bars;
import be.dbsdw.minigames.survivalcore.Decor;
import be.dbsdw.minigames.survivalcore.Items;
import be.dbsdw.minigames.survivalcore.Menu;
import be.dbsdw.minigames.survivalcore.SurvivalUi;
import be.dbsdw.minigames.survivalcore.UiSound;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

/** {@code /profile}: the player's rank with the way to the next one, key statistics and the other plugins' buttons. */
final class ProfileMenu {
    private static final int[] SECTION_SLOTS = {38, 40, 42, 37, 39, 41, 43};
    private static final List<String> TRAVEL = List.of("WALK_ONE_CM", "SPRINT_ONE_CM", "SWIM_ONE_CM", "FLY_ONE_CM",
            "AVIATE_ONE_CM", "BOAT_ONE_CM", "HORSE_ONE_CM", "MINECART_ONE_CM", "WALK_ON_WATER_ONE_CM",
            "WALK_UNDER_WATER_ONE_CM", "CROUCH_ONE_CM", "CLIMB_ONE_CM", "STRIDER_ONE_CM", "HAPPY_GHAST_ONE_CM",
            "NAUTILUS_ONE_CM");

    private final ProgressService service;
    private final LangMessages messages;

    ProfileMenu(ProgressService service, LangMessages messages) {
        this.service = service;
        this.messages = messages;
    }

    void open(Player player) {
        SurvivalUi ui = SurvivalUi.get();
        StatSource stats = service.stats(player);
        RankRules rules = service.rules();
        Rank rank = rules.rank(stats);
        Rank shown = rank.next() == null ? rank : rank.next();
        Menu menu = new Menu(6, ui.title(player, SurvivalUi.Background.PROFILE, messages.get(player, "profile.title"),
                rules.towardsNext(stats), TextColor.fromHexString(shown.color()),
                net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(rank.next() == null ? messages.get(player, "line.top")
                        : messages.get(player, "line.next", Placeholder.unparsed("rank", messages.raw(player, "rank." + rank.next().key()))))));

        menu.set(4, head(player, ui, stats, rules, rank));
        menu.set(19, stat(player, Material.CLOCK, "profile.stat.playtime", RankRules.playHours(stats)));
        menu.set(20, stat(player, Material.DIAMOND_PICKAXE, "profile.stat.mined", minedBlocks(player)));
        menu.set(21, stat(player, Material.IRON_SWORD, "profile.stat.mobs", stats.statistic("MOB_KILLS", null)));
        menu.set(22, stat(player, Material.KNOWLEDGE_BOOK, "profile.stat.advancements", stats.advancementsDone()));
        menu.set(23, stat(player, Material.LEATHER_BOOTS, "profile.stat.travelled", travelledKm(stats)));
        menu.set(24, stat(player, Material.FISHING_ROD, "profile.stat.fish", stats.statistic("FISH_CAUGHT", null)));
        menu.set(25, stat(player, Material.WHEAT, "profile.stat.bred", stats.statistic("ANIMALS_BRED", null)));

        List<ProfileSection> sections = service.sections();
        for (int i = 0; i < sections.size() && i < SECTION_SLOTS.length; i++) {
            ProfileSection section = sections.get(i);
            menu.button(SECTION_SLOTS[i], section.icon(player), e -> {
                ui.play(player, UiSound.PAGE);
                section.click(player);
            });
        }
        menu.button(49, Items.item(Material.OAK_DOOR, messages.get(player, "menu.close")), e -> player.closeInventory());
        if (!ui.hasPack(player)) {
            Decor.border(menu);
        }
        ui.play(player, UiSound.PAGE);
        menu.open(player);
    }

    private ItemStack head(Player player, SurvivalUi ui, StatSource stats, RankRules rules, Rank rank) {
        TagResolver rankName = rankTag(player, rank);
        List<Component> lore = new ArrayList<>();
        lore.add(messages.get(player, "profile.rank", rankName));
        Rank next = rank.next();
        if (next == null) {
            lore.add(messages.get(player, "profile.top"));
        } else {
            double fraction = rules.towardsNext(stats);
            lore.add(Component.empty());
            lore.add(messages.get(player, "profile.next", rankTag(player, next)));
            lore.add(ui.bar(player, fraction, 20, TextColor.fromHexString(next.color()))
                    .append(Component.text(" " + Bars.percent(fraction) + "%")));
            RankRules.Need need = rules.need(next);
            lore.add(messages.get(player, "profile.need-time",
                    Placeholder.unparsed("have", String.valueOf(RankRules.playHours(stats))),
                    Placeholder.unparsed("need", String.valueOf(need.playHours()))));
            lore.add(messages.get(player, "profile.need-advancements",
                    Placeholder.unparsed("have", String.valueOf(stats.advancementsDone())),
                    Placeholder.unparsed("need", String.valueOf(need.advancements()))));
        }
        ItemStack item = Items.item(Material.PLAYER_HEAD, messages.get(player, "profile.head",
                Placeholder.unparsed("player", player.getName())), lore);
        item.editMeta(SkullMeta.class, meta -> meta.setOwningPlayer(player));
        return item;
    }

    private TagResolver rankTag(Player player, Rank rank) {
        return Placeholder.parsed("rank", "<" + rank.color() + ">" + messages.raw(player, "rank." + rank.key()) + "</" + rank.color() + ">");
    }

    private ItemStack stat(Player player, Material icon, String key, long value) {
        return Items.item(icon, messages.get(player, key, Placeholder.unparsed("value", Numbers.format(value))));
    }

    private static long minedBlocks(Player player) {
        long sum = 0;
        for (Material material : Material.values()) {
            if (!material.isLegacy() && material.isBlock()) {
                sum += player.getStatistic(Statistic.MINE_BLOCK, material);
            }
        }
        return sum;
    }

    private static long travelledKm(StatSource stats) {
        long cm = 0;
        for (String stat : TRAVEL) {
            try {
                cm += stats.statistic(stat, null);
            } catch (IllegalArgumentException e) {
                // statistic not in this server version
            }
        }
        return cm / 100_000;
    }
}
