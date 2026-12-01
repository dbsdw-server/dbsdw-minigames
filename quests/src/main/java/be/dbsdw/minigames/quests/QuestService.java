package be.dbsdw.minigames.quests;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.progress.ProgressService;
import be.dbsdw.minigames.progress.Rank;
import be.dbsdw.minigames.progress.StatSource;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/** Quest actions for one player, called on that player's thread: snapshots, handing in items, claiming rewards. */
final class QuestService {
    private final Plugin plugin;
    private final PlayerStore store;
    private final ProgressService progress;
    private volatile QuestBook book;
    private final LangMessages messages;
    private volatile String moneyCommand;
    private volatile String perkCommand;
    private volatile ZoneId zone;
    private volatile int dailyCount;
    private volatile int weeklyCount;
    private volatile int streakEvery;
    private volatile long streakMoney;

    QuestService(Plugin plugin, PlayerStore store, ProgressService progress, QuestBook book, LangMessages messages) {
        this.plugin = plugin;
        this.store = store;
        this.progress = progress;
        this.book = book;
        this.messages = messages;
        reloadConfig();
    }

    void reload(QuestBook newBook) {
        this.book = newBook;
        reloadConfig();
    }

    private void reloadConfig() {
        moneyCommand = plugin.getConfig().getString("money-command", "eco give <player> <amount>");
        perkCommand = plugin.getConfig().getString("perk-command", "lp user <player> permission set <permission> true");
        zone = ZoneId.of(plugin.getConfig().getString("time-zone", "Europe/Brussels"));
        dailyCount = plugin.getConfig().getInt("daily.count", 3);
        weeklyCount = plugin.getConfig().getInt("weekly.count", 3);
        streakEvery = Math.max(1, plugin.getConfig().getInt("daily.streak-every", 7));
        streakMoney = plugin.getConfig().getLong("daily.streak-money", 2500);
    }

    ZonedDateTime now() {
        return ZonedDateTime.now(zone);
    }

    int streakEvery() {
        return streakEvery;
    }

    QuestBook book() {
        return book;
    }

    PlayerProgress progress(Player player) {
        return store.get(player.getUniqueId());
    }

    Snapshot snapshot(Player player) {
        StatSource stats = progress.stats(player);
        Rank rank = progress.rules().rank(stats);
        PlayerProgress data = progress(player);
        handOut(player, data, stats, rank, Quest.Pool.DAILY, dailyCount);
        handOut(player, data, stats, rank, Quest.Pool.WEEKLY, weeklyCount);
        return Snapshot.of(book, data, stats, rank);
    }

    /** Hands out a new period's daily or weekly quests when the period changed, with their goals' start values. */
    private void handOut(Player player, PlayerProgress data, StatSource stats, Rank rank, Quest.Pool pool, int count) {
        String period = Periods.id(pool, now());
        PlayerProgress.Assigned assigned = data.assigned(pool);
        if (assigned != null && assigned.period().equals(period) && assigned.quests().stream().allMatch(id -> book.quest(id) != null)) {
            return;
        }
        List<Quest> picks = pick(book.pool(pool), rank, new Random(Objects.hash(player.getUniqueId(), period, pool)), count);
        Map<String, Long> starts = new HashMap<>();
        for (Quest quest : picks) {
            for (Goal goal : quest.goals()) {
                if (goal.counts()) {
                    starts.put(quest.id() + "." + goal.id(), Snapshot.raw(goal, stats));
                }
            }
        }
        data.assign(pool, period, picks.stream().map(Quest::id).toList(), starts);
    }

    /**
     * Picks {@code count} different quests the rank may get (tier at or below it), favouring the rank's own tier
     * (weight 4) and the one below (2) over easier ones (1).
     */
    static List<Quest> pick(List<Quest> pool, Rank rank, Random random, int count) {
        List<Quest> candidates = new ArrayList<>(pool.stream().filter(q -> q.tier().ordinal() <= rank.ordinal()).toList());
        List<Quest> picks = new ArrayList<>();
        while (picks.size() < count && !candidates.isEmpty()) {
            int total = 0;
            for (Quest quest : candidates) {
                total += weight(quest, rank);
            }
            int roll = random.nextInt(total);
            for (Quest quest : candidates) {
                roll -= weight(quest, rank);
                if (roll < 0) {
                    picks.add(quest);
                    candidates.remove(quest);
                    break;
                }
            }
        }
        return picks;
    }

    private static int weight(Quest quest, Rank rank) {
        int below = rank.ordinal() - quest.tier().ordinal();
        return below == 0 ? 4 : below == 1 ? 2 : 1;
    }

    /** How many plain items of {@code material} the player carries (renamed or enchanted ones do not count). */
    static int plainCount(Player player, Material material) {
        int count = 0;
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (item != null && item.getType() == material && !item.hasItemMeta()) {
                count += item.getAmount();
            }
        }
        return count;
    }

    /** Hands in what is still needed of a deliver goal; returns how many were taken (0 when nothing could be). */
    int deliver(Player player, Quest quest, Goal goal) {
        Snapshot snapshot = snapshot(player);
        if (goal.kind() != Goal.Kind.DELIVER || snapshot.state(quest) != Snapshot.State.ACTIVE) {
            return 0;
        }
        PlayerProgress data = progress(player);
        String key = data.key(quest);
        long needed = goal.amount() - data.delivered(key, goal.id());
        Material material = Material.matchMaterial(goal.subject());
        if (needed <= 0 || material == null) {
            return 0;
        }
        int take = (int) Math.min(needed, plainCount(player, material));
        int left = take;
        ItemStack[] contents = player.getInventory().getStorageContents();
        for (int i = 0; i < contents.length && left > 0; i++) {
            ItemStack item = contents[i];
            if (item != null && item.getType() == material && !item.hasItemMeta()) {
                int used = Math.min(left, item.getAmount());
                item.setAmount(item.getAmount() - used);
                contents[i] = item.getAmount() <= 0 ? null : item;
                left -= used;
            }
        }
        player.getInventory().setStorageContents(contents);
        if (take > 0) {
            data.deliver(key, goal.id(), take);
        }
        return take;
    }

    /** Gives the reward of a complete quest once; false when it is not ready or already claimed. */
    boolean claim(Player player, Quest quest) {
        Snapshot snapshot = snapshot(player);
        PlayerProgress data = progress(player);
        if (snapshot.state(quest) != Snapshot.State.READY || !data.claim(data.key(quest))) {
            return false;
        }
        give(player, quest.reward());
        plugin.getLogger().info(player.getName() + " claimed quest " + quest.id() + " ("
                + quest.pool().name().toLowerCase(Locale.ROOT) + ", " + quest.tier().name().toLowerCase(Locale.ROOT) + ")");
        if (quest.pool() == Quest.Pool.DAILY && snapshot.periodic(Quest.Pool.DAILY).stream()
                .allMatch(q -> data.claimed(data.key(q)))) {
            java.time.LocalDate today = now().toLocalDate();
            int streak = data.streakDay(today.toString(), today.minusDays(1).toString());
            player.sendMessage(messages.get(player, "streak.day", Placeholder.unparsed("streak", Integer.toString(streak))));
            if (streak % streakEvery == 0 && streakMoney > 0) {
                give(player, new Reward(streakMoney, List.of(), List.of(), List.of()));
                player.sendMessage(messages.get(player, "streak.bonus", Placeholder.unparsed("streak", Integer.toString(streak)),
                        Placeholder.unparsed("amount", be.dbsdw.minigames.progress.Numbers.format(streakMoney))));
            }
        }
        return true;
    }

    private void give(Player player, Reward reward) {
        for (Reward.Item entry : reward.items()) {
            Material material = Material.matchMaterial(entry.material());
            if (material == null) {
                continue;
            }
            int left = entry.amount();
            while (left > 0) {
                int stack = Math.min(left, material.getMaxStackSize());
                left -= stack;
                player.getInventory().addItem(new ItemStack(material, stack)).values()
                        .forEach(rest -> player.getWorld().dropItemNaturally(player.getLocation(), rest));
            }
        }
        List<String> commands = new ArrayList<>();
        if (reward.money() > 0) {
            commands.add(moneyCommand.replace("<amount>", Long.toString(reward.money())));
        }
        for (Reward.Perk perk : reward.perks()) {
            commands.add(perkCommand.replace("<permission>", perk.permission()));
        }
        commands.addAll(reward.commands());
        String name = player.getName();
        Bukkit.getGlobalRegionScheduler().execute(plugin, () -> {
            for (String command : commands) {
                String line = command.replace("<player>", name).replace("<uuid>", player.getUniqueId().toString());
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), line.startsWith("/") ? line.substring(1) : line);
            }
        });
    }
}
