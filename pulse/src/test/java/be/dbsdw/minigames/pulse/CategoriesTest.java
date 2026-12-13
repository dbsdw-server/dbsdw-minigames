package be.dbsdw.minigames.pulse;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

class CategoriesTest {
    @Test
    void commandKeysUseTheMainNameAndOnlyListedPlainSubcommands() {
        Set<String> sub = Set.of("quests");
        assertEquals("cmd:quests daily", Categories.commandKey("quests", new String[] {"daily"}, sub));
        assertEquals("cmd:quests", Categories.commandKey("quests", new String[] {"Steve123"}, sub));
        assertEquals("cmd:home", Categories.commandKey("home", new String[] {"base"}, sub));
        assertEquals("cmd:tp", Categories.commandKey("minecraft:tp", new String[0], sub));
    }

    @Test
    void splitAndClean() {
        assertArrayEquals(new String[] {"home", "base", "2"}, Categories.split("/home  base 2"));
        assertEquals("tp", Categories.clean("Minecraft:TP"));
        assertTrue(Categories.SECRET_COMMANDS.contains("login"));
        assertTrue(Categories.MESSAGE_COMMANDS.contains("msg"));
    }

    @Test
    void kickReasonsAreClassified() {
        assertEquals("anticheat", Categories.kickClass("You have been kicked by Vulcan for Speed (A)"));
        assertEquals("ban", Categories.kickClass("You are banned from this server! Reason: griefing"));
        assertEquals("restart", Categories.kickClass("Server is restarting"));
        assertEquals("afk", Categories.kickClass("Kicked for being AFK"));
        assertEquals("staff", Categories.kickClass("Kicked by an operator."));
        assertEquals("client", Categories.kickClass("Invalid move player packet received"));
        assertEquals("other", Categories.kickClass(null));
    }
}
