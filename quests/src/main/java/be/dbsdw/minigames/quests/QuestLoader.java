package be.dbsdw.minigames.quests;

import be.dbsdw.minigames.progress.Rank;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Reads quests.yml. A quest with a mistake is skipped and reported, so one typo does not take every quest down.
 *
 * <pre>
 * unlock-after: 3
 * quests:
 *   first-tools:
 *     tier: beginner
 *     theme: mining
 *     icon: WOODEN_PICKAXE
 *     name: {en: "First Tools", nl: "Eerste gereedschap"}
 *     description: {en: "...", nl: "..."}
 *     goals:
 *       logs: {stat: MINE_BLOCK, of: ["#logs"], amount: 32, text: {en: "Chop logs", nl: "Hak stammen"}}
 *       stone: {advancement: "minecraft:story/mine_stone", text: {...}}
 *       iron: {deliver: IRON_INGOT, amount: 16, text: {...}}
 *       hours: {stat: PLAY_ONE_MINUTE, per: 72000, amount: 2, text: {...}}
 *     reward:
 *       money: 250
 *       items: ["BREAD 16", "IRON_INGOT 4"]
 *       perks: [{permission: "essentials.hat", name: {en: "/hat", nl: "/hat"}}]
 *       commands: ["say hi <player>"]
 * </pre>
 *
 * <p>{@code of} lists materials or entity types; an entry starting with {@code #} is a tag the plugin expands.
 */
final class QuestLoader {
    /** Turns an {@code of} entry into materials/entity names (tags expand to many); identity for plain names. */
    private final Function<String, List<String>> expand;
    /** Why a goal cannot be read (stat, subject), or null; checks each subject of stat goals. */
    private final BiFunction<String, String, String> statProblem;
    private final Function<String, String> materialProblem;
    private final List<String> problems = new ArrayList<>();

    QuestLoader(Function<String, List<String>> expand, BiFunction<String, String, String> statProblem,
                Function<String, String> materialProblem) {
        this.expand = expand;
        this.statProblem = statProblem;
        this.materialProblem = materialProblem;
    }

    QuestBook load(ConfigurationSection root) {
        List<Quest> quests = new ArrayList<>();
        ConfigurationSection section = root.getConfigurationSection("quests");
        if (section != null) {
            for (String id : section.getKeys(false)) {
                try {
                    quests.add(quest(id, section.getConfigurationSection(id)));
                } catch (IllegalArgumentException e) {
                    problems.add("quest " + id + ": " + e.getMessage());
                }
            }
        }
        return new QuestBook(quests, root.getInt("unlock-after", 3));
    }

    List<String> problems() {
        return List.copyOf(problems);
    }

    private Quest quest(String id, ConfigurationSection q) {
        if (q == null) {
            throw new IllegalArgumentException("is not a section");
        }
        Rank tier = Rank.parse(q.getString("tier")).orElseThrow(() ->
                new IllegalArgumentException("unknown tier " + q.getString("tier")));
        String icon = q.getString("icon", tier.icon()).toUpperCase(Locale.ROOT);
        check(materialProblem.apply(icon));
        Text name = text(q, "name");
        if (name.isEmpty()) {
            throw new IllegalArgumentException("has no name");
        }
        List<Goal> goals = new ArrayList<>();
        ConfigurationSection goalSection = q.getConfigurationSection("goals");
        if (goalSection != null) {
            for (String goalId : goalSection.getKeys(false)) {
                goals.add(goal(goalId, goalSection.getConfigurationSection(goalId)));
            }
        }
        return new Quest(id, tier, q.getString("theme", "misc"), icon, name, text(q, "description"), goals,
                reward(q.getConfigurationSection("reward")));
    }

    private Goal goal(String id, ConfigurationSection g) {
        if (g == null) {
            throw new IllegalArgumentException("goal " + id + " is not a section");
        }
        Text text = text(g, "text");
        long amount = g.getLong("amount", 1);
        if (g.isString("advancement")) {
            return new Goal(id, Goal.Kind.ADVANCEMENT, null, List.of(g.getString("advancement")), 1, 1, text);
        }
        if (g.isString("deliver")) {
            String material = g.getString("deliver").toUpperCase(Locale.ROOT);
            check(materialProblem.apply(material));
            return new Goal(id, Goal.Kind.DELIVER, null, List.of(material), amount, 1, text);
        }
        String stat = g.getString("stat");
        if (stat == null) {
            throw new IllegalArgumentException("goal " + id + " needs stat, advancement or deliver");
        }
        stat = stat.toUpperCase(Locale.ROOT);
        List<String> subjects = new ArrayList<>();
        for (String entry : g.getStringList("of")) {
            subjects.addAll(expand.apply(entry.startsWith("#") ? entry : entry.toUpperCase(Locale.ROOT)));
        }
        if (subjects.isEmpty()) {
            check(statProblem.apply(stat, null));
        }
        for (String subject : subjects) {
            check(statProblem.apply(stat, subject));
        }
        return new Goal(id, Goal.Kind.STAT, stat, subjects, amount, g.getLong("per", 1), text);
    }

    private Reward reward(ConfigurationSection r) {
        if (r == null) {
            return Reward.NONE;
        }
        List<Reward.Item> items = new ArrayList<>();
        for (String entry : r.getStringList("items")) {
            String[] parts = entry.trim().split("\\s+");
            String material = parts[0].toUpperCase(Locale.ROOT);
            check(materialProblem.apply(material));
            items.add(new Reward.Item(material, parts.length > 1 ? Integer.parseInt(parts[1]) : 1));
        }
        List<Reward.Perk> perks = new ArrayList<>();
        for (java.util.Map<?, ?> perk : r.getMapList("perks")) {
            Object permission = perk.get("permission");
            if (permission == null) {
                throw new IllegalArgumentException("a perk has no permission");
            }
            perks.add(new Reward.Perk(permission.toString(), text(perk.get("name"))));
        }
        return new Reward(r.getLong("money", 0), items, perks, r.getStringList("commands"));
    }

    private static Text text(ConfigurationSection section, String key) {
        if (section.isConfigurationSection(key)) {
            ConfigurationSection t = section.getConfigurationSection(key);
            return new Text(t.getString("en", ""), t.getString("nl", ""));
        }
        String plain = section.getString(key, "");
        return new Text(plain, plain);
    }

    private static Text text(Object value) {
        if (value instanceof java.util.Map<?, ?> map) {
            Object en = map.get("en");
            Object nl = map.get("nl");
            return new Text(en == null ? "" : en.toString(), nl == null ? "" : nl.toString());
        }
        return value == null ? Text.EMPTY : new Text(value.toString(), value.toString());
    }

    private static void check(String problem) {
        if (problem != null) {
            throw new IllegalArgumentException(problem);
        }
    }
}
