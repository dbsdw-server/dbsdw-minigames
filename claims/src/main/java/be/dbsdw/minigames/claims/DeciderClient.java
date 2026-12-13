package be.dbsdw.minigames.claims;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

/**
 * The decider container's claims API (same container and token as DbsdwWatch and DbsdwPulse). Async on the HTTP
 * client's own threads; never waited on from a region thread.
 */
final class DeciderClient {
    private final URI base;
    private final String token;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    DeciderClient(String url, String token) {
        this.base = URI.create(url.endsWith("/") ? url : url + "/");
        this.token = token;
    }

    String describe() {
        return base.toString();
    }

    CompletableFuture<JsonObject> post(String path, JsonObject body) {
        HttpRequest request = HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8)).build();
        return send(request);
    }

    CompletableFuture<JsonObject> get(String pathAndQuery) {
        HttpRequest request = HttpRequest.newBuilder(base.resolve(pathAndQuery)).timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + token).GET().build();
        return send(request);
    }

    private CompletableFuture<JsonObject> send(HttpRequest request) {
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).thenCompose(r -> {
            if (r.statusCode() / 100 != 2) {
                return CompletableFuture.failedFuture(new IOException("HTTP " + r.statusCode() + " from " + request.uri().getPath()));
            }
            try {
                JsonElement e = JsonParser.parseString(r.body().isEmpty() ? "{}" : r.body());
                if (e.isJsonArray()) {
                    // GET /commands answers with a bare list
                    JsonObject wrap = new JsonObject();
                    wrap.add("commands", e);
                    return CompletableFuture.completedFuture(wrap);
                }
                return CompletableFuture.completedFuture(e.isJsonObject() ? e.getAsJsonObject() : new JsonObject());
            } catch (RuntimeException ex) {
                return CompletableFuture.failedFuture(new IOException("bad JSON from " + request.uri().getPath(), ex));
            }
        });
    }
}
