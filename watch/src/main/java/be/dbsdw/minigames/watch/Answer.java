package be.dbsdw.minigames.watch;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.EnumMap;
import java.util.Map;

/**
 * The decider's answer to one checkpoint: probabilities for the verdict and for the next watch level.
 *
 * <p>Wire format: {@code {"verdict": {"false_alarm": p, "real_cheat": p, "unsure": p},
 * "next_check": {"rest": p, "normal": p, "alert": p, "close": p}, "model": "..."}}.
 */
public record Answer(double falseAlarm, double realCheat, double unsure, Map<WatchLevel, Double> nextCheck,
                     String model) {
    public enum Verdict { FALSE_ALARM, REAL_CHEAT, UNSURE }

    public Answer {
        nextCheck = Map.copyOf(nextCheck);
    }

    public Verdict verdict() {
        if (realCheat >= falseAlarm && realCheat >= unsure) {
            return Verdict.REAL_CHEAT;
        }
        return falseAlarm >= unsure ? Verdict.FALSE_ALARM : Verdict.UNSURE;
    }

    /** The level with the highest probability; {@code fallback} when the answer named none. */
    public WatchLevel nextLevel(WatchLevel fallback) {
        WatchLevel best = fallback;
        double bestP = -1;
        for (Map.Entry<WatchLevel, Double> e : nextCheck.entrySet()) {
            if (e.getValue() > bestP) {
                best = e.getKey();
                bestP = e.getValue();
            }
        }
        return best;
    }

    public static Answer parse(JsonObject json) {
        JsonObject verdict = json.getAsJsonObject("verdict");
        if (verdict == null) {
            throw new IllegalArgumentException("answer has no verdict");
        }
        double fa = number(verdict, "false_alarm");
        double rc = number(verdict, "real_cheat");
        double un = number(verdict, "unsure");
        double sum = fa + rc + un;
        if (!(sum > 0)) {
            throw new IllegalArgumentException("verdict probabilities sum to " + sum);
        }
        Map<WatchLevel, Double> next = new EnumMap<>(WatchLevel.class);
        JsonObject nc = json.getAsJsonObject("next_check");
        if (nc != null) {
            for (Map.Entry<String, JsonElement> e : nc.entrySet()) {
                WatchLevel level = WatchLevel.byKey(e.getKey());
                if (level != null && e.getValue().isJsonPrimitive()) {
                    next.put(level, e.getValue().getAsDouble());
                }
            }
        }
        String model = json.has("model") ? json.get("model").getAsString() : "?";
        return new Answer(fa / sum, rc / sum, un / sum, next, model);
    }

    private static double number(JsonObject o, String key) {
        JsonElement e = o.get(key);
        double v = e == null ? 0 : e.getAsDouble();
        if (!(v >= 0)) {
            throw new IllegalArgumentException(key + " is " + v);
        }
        return v;
    }
}
