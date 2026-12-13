package be.dbsdw.minigames.pulse;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuthWatchTest {
    @Test
    void kickTextsComeFromAuthMesMessageFiles(@TempDir Path dir) throws IOException {
        Files.createDirectories(dir.resolve("messages"));
        Files.writeString(dir.resolve("messages/messages_nl.yml"), """
                login:
                    wrong_password: '&cFout wachtwoord'
                    timeout_error: 'Login time-out: het duurde te lang tot je inlogde.'
                dialog:
                  login:
                    canceled: '&cJe hebt het inloggen geannuleerd.'
                """);
        Map<String, String> texts = AuthWatch.kickTexts(dir.toFile());
        assertEquals("wrong_password", AuthWatch.classify(texts, "Fout wachtwoord"));
        assertEquals("timeout", AuthWatch.classify(texts, "Login time-out: het duurde te lang tot je inlogde."));
        assertEquals("login_cancel", AuthWatch.classify(texts, "Je hebt het inloggen geannuleerd."));
        // English defaults are always known; anything else is a plain kick (whitelist, ban, server full).
        assertEquals("wrong_password", AuthWatch.classify(texts, "Wrong password!"));
        assertEquals("register_cancel", AuthWatch.classify(texts, "You have canceled the registration."));
        assertEquals("kicked", AuthWatch.classify(texts, "You are not whitelisted on this server!"));
    }

    @Test
    void plainDropsColoursAndCase() {
        assertEquals("wrong password!", AuthWatch.plain("&c&lWrong  §4password!"));
        assertEquals("", AuthWatch.plain(null));
    }

    @Test
    void outcomeOfAVisit() {
        assertEquals("ok", AuthWatch.outcome(true, true, "wrong_password")); // a wrong try, then the right one
        assertEquals("wrong_password", AuthWatch.outcome(true, false, "wrong_password"));
        assertEquals("closed", AuthWatch.outcome(false, false, null));     // closed the game at the dialog
        assertEquals("left", AuthWatch.outcome(true, false, null));        // joined, quit without logging in
    }
}
