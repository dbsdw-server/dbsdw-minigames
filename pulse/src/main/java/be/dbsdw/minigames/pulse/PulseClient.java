package be.dbsdw.minigames.pulse;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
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
 * The decider container's Pulse API (the same container and token as DbsdwWatch): {@code POST /pulse/sessions},
 * {@code /pulse/join}, {@code /pulse/label}, {@code /pulse/optout}, {@code GET /pulse/card} and {@code GET /pulse/plan/...}
 * (the Plan tab, see {@link PlanPulse}). Async on the HTTP
 * client's own threads; never called on a region thread's critical path.
 */
final class PulseClient {
    /** HTTP 422: the container refused the data itself; sending it again would not help. */
    static final class Refused extends IOException {
        private static final long serialVersionUID = 1L;

        Refused(String message) {
            super(message);
        }
    }

    private final URI base;
    private final String token;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    PulseClient(String url, String token) {
        this.base = URI.create(url.endsWith("/") ? url : url + "/");
        this.token = token;
    }

    String describe() {
        return base.toString();
    }

    CompletableFuture<JsonObject> post(String path, JsonObject body) {
        HttpRequest request = HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8)).build();
        return send(request);
    }

    /** A GET of a path with its query already encoded (e.g. {@code pulse/plan/server}). */
    CompletableFuture<JsonObject> get(String pathAndQuery) {
        HttpRequest request = HttpRequest.newBuilder(base.resolve(pathAndQuery)).timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + token).GET().build();
        return send(request);
    }

    CompletableFuture<JsonObject> card(String player) {
        HttpRequest request = HttpRequest.newBuilder(base.resolve("pulse/card?player="
                        + URLEncoder.encode(player, StandardCharsets.UTF_8))).timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + token).GET().build();
        return send(request);
    }

    private CompletableFuture<JsonObject> send(HttpRequest request) {
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).thenApply(r -> {
            String path = request.uri().getPath();
            String body = r.body() == null ? "" : r.body();
            if (r.statusCode() == 404 && path.endsWith("/card")) {
                return new JsonObject();
            }
            if (r.statusCode() == 422) {
                throw new CompletionException(new Refused(path + " refused: " + clip(body)));
            }
            if (r.statusCode() / 100 != 2) {
                throw new CompletionException(new IOException(path + " answered HTTP " + r.statusCode() + ": " + clip(body)));
            }
            JsonElement json = JsonParser.parseString(body);
            return json.isJsonObject() ? json.getAsJsonObject() : new JsonObject();
        });
    }

    private static String clip(String s) {
        return s.substring(0, Math.min(200, s.length()));
    }
}
