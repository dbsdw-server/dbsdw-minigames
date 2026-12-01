package be.dbsdw.minigames.quests;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.progress.ProgressService;
import be.dbsdw.minigames.progress.Rank;
import be.dbsdw.minigames.survivalcore.Bars;
import be.dbsdw.minigames.survivalcore.SurvivalUi;
import be.dbsdw.minigames.survivalcore.UiSound;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Runs on every progress check (DbsdwProgress, player's thread): celebrates newly complete quests once, tells about
 * newly opened tiers, and keeps the pinned quest's boss bar and action bar up to date.
 */
final class QuestTracker implements Listener {
    static final String OWNER = "quests";

    private final QuestService service;
    private final ProgressService progress;
    private final QuestTexts texts;
    private final LangMessages messages;
    /** Per online player: the last check's level and pinned-quest progress (absent until the first check). */
    private final Map<UUID, Seen> seen = new ConcurrentHashMap<>();

    private record Seen(Rank level, String pinned, long[] goals) {}

    QuestTracker(QuestService service, ProgressService progress, QuestTexts texts) {
        this.service = service;
        this.progress = progress;
        this.texts = texts;
        this.messages = texts.messages();
    }

    void check(Player player) {
        PlayerProgress data = service.progress(player);
        Snapshot snapshot = service.snapshot(player);
        Seen before = seen.get(player.getUniqueId());
        boolean first = before == null;
        int quiet = 0;
        for (Quest quest : snapshot.ready()) {
            if (!data.announced(data.key(quest))) {
                data.announce(data.key(quest));
                if (first) {
                    quiet++;
                } else {
                    celebrate(player, quest);
                }
            }
        }
        int ready = snapshot.ready().size();
        if (first && ready > 0) {
            player.sendMessage(messages.get(player, "tracker.ready-summary", Placeholder.unparsed("count", Integer.toString(ready)))
                    .clickEvent(ClickEvent.runCommand("/quests"))
                    .hoverEvent(HoverEvent.showText(messages.get(player, "tracker.open-hover"))));
        }
        if (!first && snapshot.level().ordinal() > before.level().ordinal()) {
            player.sendMessage(messages.get(player, "tracker.tier-open", texts.tierTag(player, snapshot.level()))
                    .clickEvent(ClickEvent.runCommand("/quests")));
            SurvivalUi.get().play(player, UiSound.UNLOCK);
        }
        long[] goals = pinned(player, data, snapshot, before);
        seen.put(player.getUniqueId(), new Seen(snapshot.level(), data.pinned(), goals));
        if (quiet > 0) {
            SurvivalUi.get().play(player, UiSound.COMPLETE);
        }
    }

    private void celebrate(Player player, Quest quest) {
        player.showTitle(Title.title(messages.get(player, "tracker.complete-title"), texts.name(player, quest)));
        player.sendMessage(messages.get(player, "tracker.complete-chat", texts.questTag(player, quest))
                .append(Component.space())
                .append(messages.get(player, "tracker.claim-button")
                        .clickEvent(ClickEvent.runCommand("/quests claim " + quest.id()))
                        .hoverEvent(HoverEvent.showText(messages.get(player, "tracker.claim-hover")))));
        SurvivalUi.get().play(player, UiSound.COMPLETE);
        if (quest.tier().ordinal() >= Rank.EXPERT.ordinal()) {
            for (Player other : Bukkit.getOnlinePlayers()) {
                if (other != player) {
                    other.sendMessage(messages.get(other, "tracker.broadcast",
                            Placeholder.unparsed("player", player.getName()), texts.questTag(other, quest)));
                }
            }
        }
    }

    /** Updates the pinned quest's boss bar; returns its goal values (to spot progress next time). */
    private long[] pinned(Player player, PlayerProgress data, Snapshot snapshot, Seen before) {
        Quest quest = service.book().quest(data.pinned());
        if (quest == null || snapshot.state(quest) == Snapshot.State.CLAIMED || snapshot.state(quest) == Snapshot.State.LOCKED
                || quest.periodic() && !snapshot.periodic(quest.pool()).contains(quest)) {
            progress.untrack(player, OWNER);
            return new long[0];
        }
        long[] values = new long[quest.goals().size()];
        for (int i = 0; i < values.length; i++) {
            values[i] = snapshot.goal(quest, i);
        }
        double fraction = snapshot.fraction(quest);
        Component name = snapshot.state(quest) == Snapshot.State.READY
                ? messages.get(player, "tracker.bar-ready", texts.questTag(player, quest))
                : messages.get(player, "tracker.bar", texts.questTag(player, quest),
                        Placeholder.unparsed("percent", Integer.toString(Bars.percent(fraction))));
        progress.track(player, OWNER, name, (float) fraction, QuestTexts.barColor(quest.tier()));
        if (before != null && quest.id().equals(before.pinned()) && before.goals().length == values.length) {
            int index = moved(values, before.goals());
            if (index >= 0) {
                Goal moved = quest.goals().get(index);
                progress.actionBar(player, messages.get(player, "tracker.action",
                        Placeholder.component("goal", texts.text(player, moved.text())),
                        Placeholder.unparsed("have", be.dbsdw.minigames.progress.Numbers.format(snapshot.goal(quest, index))),
                        Placeholder.unparsed("need", be.dbsdw.minigames.progress.Numbers.format(moved.amount()))));
                SurvivalUi.get().play(player, UiSound.PROGRESS);
            }
        }
        return values;
    }

    /** The first goal whose value went up since the last check, or -1. */
    static int moved(long[] now, long[] before) {
        for (int i = 0; i < now.length; i++) {
            if (now[i] > before[i]) {
                return i;
            }
        }
        return -1;
    }

    /** Forces the boss bar to follow a pin change at once. */
    void refresh(Player player) {
        check(player);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        seen.remove(event.getPlayer().getUniqueId());
    }
}
