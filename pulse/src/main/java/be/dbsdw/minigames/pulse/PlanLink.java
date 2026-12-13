package be.dbsdw.minigames.pulse;

import java.util.UUID;

/**
 * The Plan integration as the rest of the plugin sees it. Only {@link PlanPulse} touches Plan's classes, so the
 * plugin loads and runs the same when Plan is missing.
 */
interface PlanLink {
    /** Asks Plan to fetch this player's Pulse values again (after a quit, an opt-out or a new model verdict). */
    void refresh(UUID player, String name);

    /** Fetches the players whose values changed without them joining, and refreshes them. Runs async. */
    void refreshChanged();
}
