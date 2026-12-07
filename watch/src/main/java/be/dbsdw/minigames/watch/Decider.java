package be.dbsdw.minigames.watch;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.concurrent.CompletableFuture;

/** The model host: answers checkpoints, takes escalated cases, and hands out staff commands. */
public interface Decider {
    CompletableFuture<Answer> decide(JsonObject checkpoint);

    /** Sends an escalated case (checkpoint, answer and recording) on to the clip renderer and review bot. */
    CompletableFuture<Void> escalate(JsonObject escalation);

    /** Commands staff gave through the review bot for this server, e.g. "watch this player closely". */
    CompletableFuture<JsonArray> commands(String server);

    /** A decision for another plugin: the {@code /v1/decide} request and response bodies. */
    CompletableFuture<JsonObject> generic(JsonObject request);

    /** Reports what happened to a staff command (e.g. a ban): {@code {"id", "case", "ok", "detail"}}. */
    CompletableFuture<Void> result(JsonObject result);

    /**
     * Sends a batch of raw flags to the flag archive behind cheats.dbsdw.com: {@code {"server", "flags": [...]}}.
     * Deciders without an archive accept and drop it.
     */
    default CompletableFuture<Void> flags(JsonObject batch) {
        return CompletableFuture.completedFuture(null);
    }

    /**
     * Manages accounts of the staff website: {@code {"action": "add"|"remove"|"reset"|"role"|"list", "user",
     * "role", "by"}}; the answer holds a one-time setup link for add and reset.
     */
    default CompletableFuture<JsonObject> siteUsers(JsonObject request) {
        return CompletableFuture.failedFuture(new IllegalStateException(
                "no decider configured (decider.url is empty in DbsdwWatch's config)"));
    }

    /** A short label for logs and /watch status. */
    String describe();
}
