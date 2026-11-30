package be.dbsdw.minigames.paintball.match;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.paintball.rules.CoachSteps;
import be.dbsdw.minigames.paintball.rules.CoachSteps.Step;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

/**
 * The guide of the guided bomb match (/tutorial): a yellow boss bar under the match's own bar with
 * the task of the moment ("Breng de verfbom naar de bomplek ↗ 23 m"), and the first time each task
 * comes up a short explanation in chat. The bar fills as the player gets through the lessons.
 */
final class TutorialCoach {
    private static final String[] ARROWS = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};
    /** Steps that teach something; the bar is full when the player has seen them all. */
    private static final Set<Step> LESSONS = EnumSet.of(Step.BUY_FIRST, Step.CARRY, Step.PLANT, Step.GUARD,
            Step.BUY_KIT, Step.DEFEND, Step.DEFUSE_GO, Step.DEFUSE);

    final UUID pupil;
    private final LangMessages messages;
    private final BossBar bar;
    private final Set<Step> told = EnumSet.noneOf(Step.class);
    private Step step;
    private boolean shown;

    TutorialCoach(UUID pupil, LangMessages messages) {
        this.pupil = pupil;
        this.messages = messages;
        this.bar = BossBar.bossBar(Component.empty(), 0f, BossBar.Color.YELLOW, BossBar.Overlay.NOTCHED_10);
    }

    /** The welcome at the start of the match. */
    void welcome(Player p) {
        p.sendMessage(messages.get(p, "tutorial.coach.welcome"));
    }

    /**
     * Called a few times a second: works out the task, explains it the first time, and updates the bar.
     * {@code target} gives where a task that points the way leads, or null.
     */
    void update(Player p, CoachSteps.View view, Function<Step, Location> target) {
        if (!shown) {
            p.showBossBar(bar);
            shown = true;
        }
        Step now = CoachSteps.step(view);
        if (now != step) {
            step = now;
            if (told.add(now)) {
                p.sendMessage(messages.get(p, "tutorial.coach.tip-prefix")
                        .append(messages.get("tutorial.tip." + key(now))));
                p.playSound(p, Sound.BLOCK_NOTE_BLOCK_PLING, 0.7f, 1.6f);
            }
        }
        Component text = messages.get("tutorial.task." + key(now));
        Location to = CoachSteps.pointsTheWay(now) ? target.apply(now) : null;
        if (to != null && to.getWorld() == p.getWorld()) {
            Location from = p.getLocation();
            float yaw = CoachSteps.yawTo(from.getX(), from.getZ(), to.getX(), to.getZ());
            long metres = Math.round(Math.hypot(to.getX() - from.getX(), to.getZ() - from.getZ()));
            text = text.append(messages.get("tutorial.task.way",
                    Placeholder.unparsed("arrow", ARROWS[CoachSteps.arrow(from.getYaw(), yaw)]),
                    Placeholder.unparsed("metres", Long.toString(metres))));
        }
        bar.name(messages.get("tutorial.task.prefix").append(text));
        long learned = told.stream().filter(LESSONS::contains).count();
        bar.progress(Math.min(1f, learned / (float) LESSONS.size()));
    }

    /** The round is over: say what it meant. */
    void roundOver(Player p, boolean won, boolean swapNext) {
        p.sendMessage(messages.get(p, "tutorial.coach.tip-prefix").append(messages.get(won
                ? "tutorial.coach.round-won" : "tutorial.coach.round-lost")));
        if (swapNext) {
            p.sendMessage(messages.get(p, "tutorial.coach.tip-prefix").append(messages.get("tutorial.coach.swap")));
        }
    }

    void end(Player p) {
        if (p != null) {
            p.hideBossBar(bar);
        }
    }

    private static String key(Step s) {
        return s.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
