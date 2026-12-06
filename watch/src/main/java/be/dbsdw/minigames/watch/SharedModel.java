package be.dbsdw.minigames.watch;

import be.dbsdw.minigames.watch.api.Decision;
import be.dbsdw.minigames.watch.api.DecisionModel;
import be.dbsdw.minigames.watch.api.Question;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** The {@link DecisionModel} other plugins get from the services manager; it follows config reloads. */
final class SharedModel implements DecisionModel {
    private static final Gson GSON = new Gson();
    private final Supplier<Decider> decider;

    SharedModel(Supplier<Decider> decider) {
        this.decider = decider;
    }

    @Override
    public boolean available() {
        return !(decider.get() instanceof StubDecider);
    }

    @Override
    public CompletableFuture<Decision> decide(String client, Object state, Map<String, Question> questions,
                                              Priority priority) {
        JsonObject request;
        try {
            request = request(client, state, questions, priority);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
        return decider.get().generic(request).thenApply(SharedModel::parse);
    }

    static JsonObject request(String client, Object state, Map<String, Question> questions, Priority priority) {
        if (questions.isEmpty()) {
            throw new IllegalArgumentException("ask at least one question");
        }
        JsonObject r = new JsonObject();
        r.addProperty("client", client);
        r.addProperty("priority", priority.name().toLowerCase(Locale.ROOT));
        r.add("state", state instanceof JsonElement json ? json : GSON.toJsonTree(state));
        JsonObject qs = new JsonObject();
        questions.forEach((id, q) -> qs.add(id, question(q)));
        r.add("questions", qs);
        return r;
    }

    static JsonObject question(Question q) {
        JsonObject o = new JsonObject();
        o.addProperty("type", q.type());
        o.addProperty("instructions", q.instructions());
        switch (q.type()) {
            case "choice" -> {
                JsonObject crit = new JsonObject();
                q.options().forEach(crit::addProperty);
                o.add("criteria", crit);
            }
            case "score" -> {
                JsonArray crit = new JsonArray();
                q.levels().forEach(crit::add);
                o.add("criteria", crit);
            }
            default -> {
                // yes/no: no criteria
            }
        }
        return o;
    }

    static Decision parse(JsonObject body) {
        Map<String, Decision.Answer> answers = new HashMap<>();
        for (Map.Entry<String, JsonElement> e : body.getAsJsonObject("answers").entrySet()) {
            JsonObject a = e.getValue().getAsJsonObject();
            Map<String, Double> probs = new HashMap<>();
            a.getAsJsonObject("probabilities").entrySet()
                    .forEach(p -> probs.put(p.getKey(), p.getValue().getAsDouble()));
            answers.put(e.getKey(), new Decision.Answer(a.get("choice").getAsString(), probs));
        }
        return new Decision(answers, body.has("model") ? body.get("model").getAsString() : "?");
    }
}
