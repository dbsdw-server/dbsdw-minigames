package be.dbsdw.minigames.watch;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.concurrent.CompletableFuture;

/** Stub mode (no decider url): every checkpoint gets the same configured answer; nothing leaves the server. */
public final class StubDecider implements Decider {
    private final Answer answer;

    public StubDecider(Answer answer) {
        this.answer = answer;
    }

    @Override
    public CompletableFuture<Answer> decide(JsonObject checkpoint) {
        return CompletableFuture.completedFuture(answer);
    }

    @Override
    public CompletableFuture<Void> escalate(JsonObject escalation) {
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<JsonArray> commands(String server) {
        return CompletableFuture.completedFuture(new JsonArray());
    }

    @Override
    public CompletableFuture<JsonObject> generic(JsonObject request) {
        return CompletableFuture.failedFuture(new IllegalStateException(
                "no decider configured (decider.url is empty in DbsdwWatch's config)"));
    }

    @Override
    public CompletableFuture<Void> result(JsonObject result) {
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public String describe() {
        return "stub";
    }
}
