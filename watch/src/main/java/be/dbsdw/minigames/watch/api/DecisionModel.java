package be.dbsdw.minigames.watch.api;

import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * The local decision model (Jev-Style 0.8B on node1), shared by every DBSDW plugin. DbsdwWatch registers it
 * with Bukkit's services manager:
 * <pre>{@code
 * DecisionModel model = Bukkit.getServicesManager().load(DecisionModel.class);   // null without DbsdwWatch
 * model.decide("DbsdwQuests", Map.of("player", name, "quests_done", 3, "minutes_today", 12),
 *         Map.of("stay", Question.yesNo("Will this player come back tomorrow?")), Priority.LOW)
 *     .thenAccept(d -> log(d.answer("stay").yes()));
 * }</pre>
 * Rules: the answer comes back on an HTTP thread, never the server thread; hop to the right scheduler before
 * touching the world. The state is small (at most 6000 characters of JSON, about 1000 tokens): send numbers
 * and short facts, not logs. At most 8 questions per call; they are answered in one pass. Anticheat
 * checkpoints always go first, then NORMAL, then LOW. No player data leaves our own hardware.
 */
public interface DecisionModel {
    /** NORMAL: a player is waiting (seconds). LOW: batch work, may wait hours while the model is busy. */
    enum Priority { NORMAL, LOW }

    /**
     * Asks the model. {@code state} is a String, a Map/List (made into JSON) or a Gson JsonElement.
     * The future fails with {@link IllegalStateException} when no decider is configured, and with an
     * IOException when the decider refuses (bad request, queue full) or cannot be reached.
     *
     * @param client the calling plugin's name, for the decider's call log
     */
    CompletableFuture<Decision> decide(String client, Object state, Map<String, Question> questions,
                                       Priority priority);

    /** Whether a real decider is configured (false in stub mode). */
    boolean available();
}
