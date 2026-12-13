package be.dbsdw.minigames.pulse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.djrapitops.plan.extension.NotReadyException;
import com.djrapitops.plan.extension.extractor.ExtensionExtractor;
import com.djrapitops.plan.extension.table.Table;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The Plan tab against a fake decider: Plan accepts the annotations, and the values come out as Plan wants them. */
class PlanPulseTest {
    private static final UUID KNOWN = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID GONE = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private final Map<String, String> answers = new ConcurrentHashMap<>();
    private final AtomicInteger calls = new AtomicInteger();
    private HttpServer http;
    private PlanPulse plan;

    @BeforeEach
    void start() throws IOException {
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/", ex -> {
            calls.incrementAndGet();
            String key = ex.getRequestURI().getPath() + (ex.getRequestURI().getQuery() == null ? "" : "?" + ex.getRequestURI().getQuery());
            String body = answers.get(key);
            boolean auth = ("Bearer secret").equals(ex.getRequestHeaders().getFirst("Authorization"));
            byte[] out = (body == null || !auth ? "{\"error\":\"no\"}" : body).getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(body == null ? 404 : auth ? 200 : 401, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        http.start();
        plan = new PlanPulse(new PulseClient("http://127.0.0.1:" + http.getAddress().getPort(), "secret"),
                Logger.getLogger("PlanPulseTest"));
        answers.put("/pulse/plan/player?uuid=" + KNOWN, """
                {"found": true, "name": "Player1", "status": "Gestopt", "why": "12 d niet gespeeld", "risk": null,
                 "stop_reason": "Frustratie (dood, items kwijt, griefing)", "stay_reason": null, "player_type": null,
                 "suggestion": "Even praten", "checked": 1765000000000, "days_14": 1, "first_seen": 1760000000000,
                 "sessions_30": 9, "active_ms_30": 3600000, "frustration_30": 2, "kicks_30": 0, "afk_share": 0.17,
                 "alone_share": 0.0, "ping_avg": 40, "tps_min": 19.8, "brand": "fabric",
                 "frustration": [["Rage-quit (weg kort na dood of verlies)", 1], ["Dood met itemverlies", 1]],
                 "commands": [["/quests", 20]], "failed": [["/hme", 9]],
                 "friends": [{"uuid": "x", "name": "Player2", "near_min": 40, "msgs": 4}]}""");
        answers.put("/pulse/plan/player?uuid=" + GONE, "{\"found\": false}");
        answers.put("/pulse/plan/server", """
                {"today": 3, "week": 10, "month": 25, "new_week": 2, "new_month": 6, "stickiness": 0.214,
                 "hours_month": 12.5, "session_median_min": 31.4, "report_week": "2026-W50",
                 "statuses": [["Nieuw", 2], ["Actief", 9]],
                 "at_risk": [{"name": "Player3", "risk": 0.72, "status": "Actief", "reason": null}],
                 "churn": [{"name": "Player1", "away_days": 12, "days_before": 5, "reason": "Frustratie"}],
                 "frustration": [["Gekickt", 1, 0]], "funnel": [["Eerste keer gejoind", 6, 6], ["3e sessie", 2, 4]],
                 "biggest_drop": "3e sessie"}""");
    }

    @AfterEach
    void stop() {
        http.stop(0);
    }

    @Test
    void planAcceptsTheAnnotations() {
        ExtensionExtractor extractor = new ExtensionExtractor(plan);
        extractor.validateAnnotations(); // throws on what Plan would refuse
        assertEquals(List.of(), extractor.getWarnings());
        assertEquals("Pulse", plan.getPluginName());
    }

    @Test
    void aKnownPlayersValues() {
        assertTrue(plan.pulseData(KNOWN));
        assertTrue(plan.pulseVerdict(KNOWN));
        assertFalse(plan.pulseRisk(KNOWN)); // no risk for a stopped player: Plan drops the old one
        assertTrue(plan.pulseRecent(KNOWN));
        assertEquals("Gestopt", plan.status(KNOWN));
        assertEquals("Onzeker", plan.stayReason(KNOWN));
        assertEquals("Even praten", plan.suggestion(KNOWN));
        assertEquals("40 ms", plan.ping(KNOWN));
        assertEquals(3_600_000L, plan.active30(KNOWN));
        Table friends = plan.friends(KNOWN);
        assertEquals(1, friends.getRows().size());
        assertEquals("40 min", friends.getRows().get(0)[1]);
        assertEquals("1 u 25 min", PlanPulse.duration(85));
        assertEquals("/hme", plan.failedCommands(KNOWN).getRows().get(0)[0]);
        assertEquals(1, calls.get()); // one fetch serves all of the player's providers
    }

    @Test
    void anOptedOutPlayerFailsEveryCondition() {
        assertFalse(plan.pulseData(GONE));
        assertFalse(plan.pulseVerdict(GONE));
        assertFalse(plan.pulseRisk(GONE));
        assertFalse(plan.pulseRecent(GONE));
    }

    @Test
    void theServerValues() {
        assertEquals(25, plan.month());
        assertEquals("21%", plan.stickiness());
        assertEquals("31 min", plan.sessionMedian());
        assertEquals(45_000_000L, plan.hoursMonth());
        Object[] risk = plan.atRisk().getRows().get(0);
        assertEquals("72%", risk[1]);
        assertEquals("Onzeker", risk[3]);
        assertEquals("50%", plan.funnel().getRows().get(1)[3]);
    }

    @Test
    void anUnreachableDeciderKeepsPlansOldValues() {
        http.stop(0);
        UUID other = UUID.fromString("00000000-0000-0000-0000-000000000003");
        assertThrows(NotReadyException.class, () -> plan.pulseData(other));
        assertThrows(NotReadyException.class, () -> plan.today());
    }
}
