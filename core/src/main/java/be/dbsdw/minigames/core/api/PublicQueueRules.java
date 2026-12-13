package be.dbsdw.minigames.core.api;

/**
 * How a game's public queue for a mode behaves when it is one queue per mode with a wait limit: it
 * aims for {@code targetPerTeam} players per team and starts at once when it has that many; the
 * player who has waited longest is told how it works after {@code noticeSeconds}, and after
 * {@code maxWaitSeconds} the match starts with whoever is queued (at least {@code minPerTeam} per team).
 */
public record PublicQueueRules(int minPerTeam, int targetPerTeam, int noticeSeconds, int maxWaitSeconds) {
    public PublicQueueRules {
        if (minPerTeam < 1 || minPerTeam > targetPerTeam) {
            throw new IllegalArgumentException("need 1 <= minPerTeam <= targetPerTeam");
        }
        if (noticeSeconds <= 0 || noticeSeconds >= maxWaitSeconds) {
            throw new IllegalArgumentException("need 0 < noticeSeconds < maxWaitSeconds");
        }
    }

    /** Paintball: aims for 3v3, starts with at least 1v1, notice after 1 minute, start after 2. */
    public static PublicQueueRules paintballDefaults() {
        return new PublicQueueRules(1, 3, 60, 120);
    }

    /** The mode as the public queue plays it: the same game, id, names, teams and features, these team limits. */
    public ModeSpec apply(ModeSpec mode) {
        return new ModeSpec(mode.gameId(), mode.id(), mode.names(), mode.teams(), minPerTeam, targetPerTeam,
                mode.features());
    }
}
