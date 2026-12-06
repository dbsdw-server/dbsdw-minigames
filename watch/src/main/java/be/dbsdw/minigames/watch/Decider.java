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

    /** A short label for logs and /watch status. */
    String describe();
}
