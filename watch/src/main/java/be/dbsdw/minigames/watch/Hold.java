package be.dbsdw.minigames.watch;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/**
 * A player held until staff review their case. On survival the kinds decide what the player cannot do; on the
 * minigames server a held player waits in the review box.
 *
 * @param trip  true when the hard threshold made the case (the model was skipped)
 * @param since epoch millis
 */
public record Hold(UUID id, String name, String caseId, Set<HoldKind> kinds, boolean trip, long since) {
    public Hold {
        kinds = kinds.isEmpty() ? EnumSet.noneOf(HoldKind.class) : EnumSet.copyOf(kinds);
    }

    public boolean has(HoldKind kind) {
        return kinds.contains(kind);
    }

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("uuid", id.toString());
        o.addProperty("player", name);
        o.addProperty("case", caseId);
        JsonArray k = new JsonArray();
        kinds.forEach(kind -> k.add(kind.key()));
        o.add("kinds", k);
        o.addProperty("trip", trip);
        o.addProperty("since", since);
        return o;
    }

    public static Hold fromJson(JsonObject o) {
        Set<HoldKind> kinds = EnumSet.noneOf(HoldKind.class);
        if (o.has("kinds")) {
            o.getAsJsonArray("kinds").forEach(e -> {
                HoldKind k = HoldKind.byKey(e.getAsString());
                if (k != null) {
                    kinds.add(k);
                }
            });
        }
        return new Hold(UUID.fromString(o.get("uuid").getAsString()), o.get("player").getAsString(),
                o.has("case") ? o.get("case").getAsString() : "", kinds,
                o.has("trip") && o.get("trip").getAsBoolean(), o.has("since") ? o.get("since").getAsLong() : 0);
    }
}
