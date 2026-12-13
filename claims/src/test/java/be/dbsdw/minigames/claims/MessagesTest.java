package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import be.dbsdw.minigames.lang.MessageParity;
import be.dbsdw.minigames.lang.TextBook;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Both message files match, and every key the code uses exists (a missing key shows as a raw key in game). */
class MessagesTest {
    private static final Pattern KEY = Pattern.compile(
            "\"((?:claim|raid|combat|team|offer|offers|status|unclaim|escape|map|request|command|dialog|tutorial|menu)\\.[a-z0-9.-]+)\"");
    /** Config paths that look like message keys. */
    private static final Set<String> NOT_MESSAGES = Set.of("combat.seconds", "combat.blocked-commands", "raid.fresh-minutes");

    private static Map<String, String> load(String name) throws IOException {
        try (InputStream in = MessagesTest.class.getResourceAsStream("/" + name)) {
            return TextBook.flatten(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    @Test
    void englishAndDutchMatch() throws IOException {
        Map<String, String> en = load("messages_en.yml");
        Map<String, String> nl = load("messages_nl.yml");
        assertFalse(en.isEmpty());
        assertEquals(List.of(), MessageParity.problems(en, nl));
    }

    @Test
    void everyUsedKeyExists() throws IOException {
        Map<String, String> en = load("messages_en.yml");
        Set<String> used = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                Matcher m = KEY.matcher(Files.readString(f));
                while (m.find()) {
                    if (!NOT_MESSAGES.contains(m.group(1)) && !m.group(1).endsWith(".")) {
                        used.add(m.group(1));
                    }
                }
            }
        }
        for (Status s : Status.values()) {
            used.add(ClaimCommand.statusKey(s));
        }
        for (ClaimBook.Result r : ClaimBook.Result.values()) {
            used.add("claim.refused." + r.name().toLowerCase(Locale.ROOT).replace('_', '-'));
        }
        for (int page = 1; page <= OfferService.TUTORIAL_PAGES; page++) {
            used.add("tutorial." + page + ".title");
            used.add("tutorial." + page + ".text");
        }
        for (String reason : OfferService.REASONS) {
            used.add("claim.why." + reason);
        }
        for (String button : List.of("offer.rules", "claim.first.accept", "tutorial.back", "tutorial.next",
                "tutorial.skip", "tutorial.done", "dialog.confirm", "dialog.cancel")) {
            used.add(button + "-chat");
        }
        List<String> missing = new ArrayList<>();
        for (String k : used) {
            if (!en.containsKey(k)) {
                missing.add(k);
            }
        }
        assertFalse(used.size() < 80, "key scan found too little: " + used.size());
        assertEquals(List.of(), missing);
    }
}
