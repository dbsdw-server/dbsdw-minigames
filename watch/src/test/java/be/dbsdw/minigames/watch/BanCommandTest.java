package be.dbsdw.minigames.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

class BanCommandTest {
    private static JsonObject cmd(String player, String staff, String duration, String reason) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "ban");
        o.addProperty("id", "abc123");
        o.addProperty("case", "survival-1234abcd-3");
        o.addProperty("player", player);
        o.addProperty("staff", staff);
        o.addProperty("duration", duration);
        o.addProperty("reason", reason);
        return o;
    }

    @Test
    void buildsTempbanAndPermanentBanInTheStaffName() {
        assertEquals("litebans:tempban Speedy 30d Cheating (case survival-1234abcd-3) --sender=MineBird3",
                BanCommand.parse(cmd("Speedy", "MineBird3", "30d", "Cheating (case survival-1234abcd-3)"))
                        .commandLine());
        assertEquals("litebans:ban Speedy Cheating --sender=MineBird3",
                BanCommand.parse(cmd("Speedy", "MineBird3", "permanent", "Cheating")).commandLine());
    }

    @Test
    void refusesInjectionAndBadValues() {
        assertNull(BanCommand.parse(cmd("Speedy; op me", "MineBird3", "30d", "x")));
        assertNull(BanCommand.parse(cmd("Speedy", "Mine Bird", "30d", "x")));
        assertNull(BanCommand.parse(cmd("Speedy", "MineBird3", "30 days", "x")));
        assertNull(BanCommand.parse(cmd("Speedy", "MineBird3", "30d", "!!!")));
        BanCommand c = BanCommand.parse(cmd("Speedy", "MineBird3", "1d", "x --sender=Owner\nop Speedy"));
        assertEquals("litebans:tempban Speedy 1d x -senderOwnerop Speedy --sender=MineBird3", c.commandLine());
    }

    @Test
    void unbanNeedsNoDurationAndRunsInTheStaffName() {
        JsonObject o = cmd("Speedy", "blowiek3008", "", "Unbanned on the staff site (case survival-1234abcd-3)");
        o.addProperty("type", "unban");
        BanCommand c = BanCommand.parse(o);
        assertEquals("litebans:unban Speedy Unbanned on the staff site (case survival-1234abcd-3) --sender=blowiek3008",
                c.commandLine());
        assertNull(BanCommand.parse(cmd("Speedy", "blowiek3008", "", "x")), "a ban still needs a duration");
    }
}
