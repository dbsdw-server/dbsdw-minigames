package be.dbsdw.minigames.watch;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Talks to the decider container over HTTP with a bearer token: {@code POST /checkpoint}, {@code POST
 * /escalate}, {@code POST /flags}, {@code POST /site/users}, {@code GET /commands?server=...}. All calls are async on the HTTP client's own threads.
 */
public final class HttpDecider implements Decider {
    /** Calls that never wait for the model (flag archive, site accounts) give up quickly. */
    private static final Duration QUICK = Duration.ofSeconds(20);
    private final URI base;
    private final String token;
    private final Duration timeout;
    private final HttpClient http;

    public HttpDecider(String url, String token, Duration timeout) {
        this.base = URI.create(url.endsWith("/") ? url : url + "/");
        this.token = token;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @Override
    public CompletableFuture<Answer> decide(JsonObject checkpoint) {
        return post("checkpoint", checkpoint).thenApply(body -> Answer.parse(JsonParser.parseString(body)
                .getAsJsonObject()));
    }

    @Override
    public CompletableFuture<Void> escalate(JsonObject escalation) {
        return post("escalate", escalation).thenApply(body -> null);
    }

    @Override
    public CompletableFuture<JsonArray> commands(String server) {
        HttpRequest request = request("commands?server=" + URLEncoder.encode(server, StandardCharsets.UTF_8))
                .GET().build();
        return send(request).thenApply(body -> {
            JsonElement json = JsonParser.parseString(body);
            return json.isJsonArray() ? json.getAsJsonArray() : new JsonArray();
        });
    }

    @Override
    public CompletableFuture<JsonObject> generic(JsonObject request) {
        return post("v1/decide", request).thenApply(body -> JsonParser.parseString(body).getAsJsonObject());
    }

    @Override
    public CompletableFuture<Void> result(JsonObject result) {
        return post("commands/result", result).thenApply(body -> null);
    }

    @Override
    public CompletableFuture<Void> flags(JsonObject batch) {
        return post("flags", batch, QUICK).thenApply(body -> null);
    }

    @Override
    public CompletableFuture<JsonObject> siteUsers(JsonObject request) {
        return post("site/users", request, QUICK).thenApply(body -> JsonParser.parseString(body).getAsJsonObject());
    }

    @Override
    public String describe() {
        return base.toString();
    }

    private CompletableFuture<String> post(String path, JsonObject body) {
        return post(path, body, timeout);
    }

    private CompletableFuture<String> post(String path, JsonObject body, Duration limit) {
        HttpRequest request = request(path).timeout(limit)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
        return send(request);
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(base.resolve(path))
                .timeout(timeout)
                .header("Authorization", "Bearer " + token);
    }

    private CompletableFuture<String> send(HttpRequest request) {
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .thenApply(response -> {
                    if (response.statusCode() / 100 != 2) {
                        throw new CompletionException(new java.io.IOException(
                                request.uri().getPath() + " answered HTTP " + response.statusCode() + ": "
                                        + response.body().substring(0, Math.min(200, response.body().length()))));
                    }
                    return response.body();
                });
    }
}
