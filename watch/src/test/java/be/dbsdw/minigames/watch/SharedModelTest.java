package be.dbsdw.minigames.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.watch.api.Decision;
import be.dbsdw.minigames.watch.api.DecisionModel;
import be.dbsdw.minigames.watch.api.Question;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.junit.jupiter.api.Test;

class SharedModelTest {
    @Test
    void requestCarriesStateQuestionsAndPriority() {
        Map<String, Question> qs = new LinkedHashMap<>();
        qs.put("stay", Question.yesNo("Back tomorrow?"));
        qs.put("quest", Question.choice("Which quest?", "fishing", "mining"));
        qs.put("mood", Question.score("How happy?", "sad", "ok", "happy"));
        JsonObject r = SharedModel.request("DbsdwQuests", Map.of("quests_done", 3), qs, DecisionModel.Priority.LOW);
        assertEquals("low", r.get("priority").getAsString());
        assertEquals(3, r.getAsJsonObject("state").get("quests_done").getAsInt());
        JsonObject q = r.getAsJsonObject("questions");
        assertFalse(q.getAsJsonObject("stay").has("criteria"));
        assertTrue(q.getAsJsonObject("quest").getAsJsonObject("criteria").get("fishing").isJsonNull());
        assertEquals(3, q.getAsJsonObject("mood").getAsJsonArray("criteria").size());
    }

    @Test
    void parsesAnswers() {
        Decision d = SharedModel.parse(JsonParser.parseString("""
                {"answers": {"stay": {"choice": "true", "probabilities": {"true": 0.8, "false": 0.2}},
                             "mood": {"choice": "2", "probabilities": {"0": 0.1, "1": 0.2, "2": 0.7}}},
                 "model": "m"}""").getAsJsonObject());
        assertEquals(0.8, d.answer("stay").yes(), 1e-9);
        assertEquals(2, d.answer("mood").level());
        assertEquals(0.7, d.answer("mood").confidence(), 1e-9);
    }

    @Test
    void stubModeIsNotAvailableAndFailsClearly() {
        SharedModel m = new SharedModel(() -> new StubDecider(TestFlags.answer(1, 0, 0, WatchLevel.NORMAL)));
        assertFalse(m.available());
        ExecutionException e = org.junit.jupiter.api.Assertions.assertThrows(ExecutionException.class,
                () -> m.decide("x", "s", Map.of("q", Question.yesNo("?")), DecisionModel.Priority.NORMAL).get());
        assertTrue(e.getCause() instanceof IllegalStateException);
    }
}
