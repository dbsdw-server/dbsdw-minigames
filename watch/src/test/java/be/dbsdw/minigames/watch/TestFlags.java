package be.dbsdw.minigames.watch;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

final class TestFlags {
    private TestFlags() {
    }

    static Flag flag(long time, String check) {
        return new Flag(time, check, "movement", 3, 20, false, "dy=0.42", FlagContext.unknown());
    }

    static Flag flag(long time, String check, Set<String> situation, double speed, double max) {
        FlagContext c = new FlagContext(80, 90, 19.9, "fabric", 775, "survival", situation, speed, max, 0.42,
                false, Double.NaN, 4, 12, "world", 10.5, 64, -3.25);
        return new Flag(time, check, "movement", 5, 20, true, "info", c);
    }

    static Answer answer(double falseAlarm, double realCheat, double unsure, WatchLevel next) {
        Map<WatchLevel, Double> nc = new EnumMap<>(WatchLevel.class);
        nc.put(next, 0.9);
        return new Answer(falseAlarm, realCheat, unsure, nc, "test");
    }
}
