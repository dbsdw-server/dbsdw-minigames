package be.dbsdw.minigames.core.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class GameTypeRoomModeTest {
    private final ModeSpec open = new ModeSpec("g", "open", "Open", 2, 1, 4, Set.of());
    private final ModeSpec hidden = new ModeSpec("g", "hidden", "Hidden", 2, 1, 4, Set.of());

    /** A game with these two modes; {@code roomMode} says no to the hidden one unless left to the default. */
    private GameType game(boolean useDefault) {
        InvocationHandler handler = (proxy, method, args) -> {
            if (method.getName().equals("modes")) {
                return List.of(open, hidden);
            }
            if (method.getName().equals("roomMode") && !useDefault) {
                return args[0] != hidden;
            }
            return InvocationHandler.invokeDefault(proxy, method, args);
        };
        return (GameType) Proxy.newProxyInstance(GameType.class.getClassLoader(), new Class<?>[] {GameType.class}, handler);
    }

    @Test
    void everyModeIsARoomModeByDefault() {
        GameType game = game(true);
        assertTrue(game.roomMode(open));
        assertEquals(List.of(open, hidden), GameType.roomModes(game));
    }

    @Test
    void modesThatSayNoAreLeftOut() {
        assertEquals(List.of(open), GameType.roomModes(game(false)));
    }
}
