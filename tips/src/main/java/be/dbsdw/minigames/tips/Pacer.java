package be.dbsdw.minigames.tips;

import java.util.Collection;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Decides which tip (if any) a player gets now, so tips stay gentle: not right after login, not too often, not
 * while AFK or fighting, a done tip never and a shown-but-not-done tip only once more, much later.
 */
final class Pacer {
    /** Active seconds after login before the first tip. */
    static final long FIRST_DELAY = 180;
    /** Active seconds between two tips. */
    static final long GAP = 900;
    /** Active seconds before a shown, not done tip may come once more. */
    static final long RETRY = 7200;
    /** Total active seconds before ladder tips start. */
    static final long LADDER_FROM = 600;
    static final int MAX_SHOWS = 2;

    /** The player right now: active seconds since login, AFK, in combat. */
    record Now(long sessionActive, boolean afk, boolean combat) {}

    private Pacer() {}

    /** Whether any tip may come now. */
    static boolean clockReady(TipState state, Now now) {
        if (now.afk() || now.combat() || now.sessionActive() < FIRST_DELAY) {
            return false;
        }
        return state.lastTip() < 0 || state.active() - state.lastTip() >= GAP;
    }

    /** Not done, shown fewer than {@link #MAX_SHOWS} times and, when shown before, long enough ago. */
    static boolean eligible(TipState state, String id) {
        if (state.done(id)) {
            return false;
        }
        TipState.Shown shown = state.shown(id);
        return shown.count() == 0 || (shown.count() < MAX_SHOWS && state.active() - shown.at() >= RETRY);
    }

    /**
     * The tip to show now: the first queued moment tip that may come, else the first ladder tip that may come (once
     * the player has played {@link #LADDER_FROM}), else nothing. {@code canShow} says whether a tip fits the player
     * at all (permission, rank).
     */
    static Optional<Tip> next(TipState state, Now now, Collection<String> queued, Predicate<Tip> canShow) {
        if (!clockReady(state, now)) {
            return Optional.empty();
        }
        for (String id : queued) {
            Tip tip = Tips.get(id);
            if (tip != null && eligible(state, id) && canShow.test(tip)) {
                return Optional.of(tip);
            }
        }
        if (state.active() < LADDER_FROM) {
            return Optional.empty();
        }
        for (Tip tip : Tips.ALL) {
            if (tip.kind() == Tip.Kind.LADDER && eligible(state, tip.id()) && canShow.test(tip)) {
                return Optional.of(tip);
            }
        }
        return Optional.empty();
    }
}
