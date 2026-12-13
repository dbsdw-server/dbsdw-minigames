package be.dbsdw.minigames.bridge.gate;

import be.dbsdw.minigames.travel.EventPresence;
import be.dbsdw.minigames.travel.EventStatus;
import be.dbsdw.minigames.travel.PayoutSignature;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Signed requests to the event plugin on the minigame server ({@code /event/presence}, {@code /event/leave}). */
final class EventClient {
    private static final Duration TIMEOUT = Duration.ofSeconds(4);
    private static final String PRESENCE = "/event/presence";
    private static final String LEAVE = "/event/leave";

    private final URI base;
    private final PayoutSignature signature;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    EventClient(URI base, PayoutSignature signature) {
        this.base = base;
        this.signature = signature;
    }

    /** Tells who is online here; the answer is the event's status (empty when it cannot be read). */
    Optional<EventStatus> presence(List<UUID> online) throws IOException, InterruptedException {
        return EventStatus.decode(send(PRESENCE, new EventPresence(online).encode()));
    }

    /** Takes a player out of the queue; the answer is {@code ok}, {@code none} (not queued) or {@code bad}. */
    String leave(UUID player) throws IOException, InterruptedException {
        return send(LEAVE, player.toString()).strip();
    }

    private String send(String path, String body) throws IOException, InterruptedException {
        long now = System.currentTimeMillis() / 1000;
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + path)).timeout(TIMEOUT)
                .header(PayoutSignature.TIME_HEADER, String.valueOf(now))
                .header(PayoutSignature.SIGNATURE_HEADER, signature.sign("POST", path, now, body))
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException(path + " answered " + response.statusCode());
        }
        return response.body() == null ? "" : response.body();
    }
}
