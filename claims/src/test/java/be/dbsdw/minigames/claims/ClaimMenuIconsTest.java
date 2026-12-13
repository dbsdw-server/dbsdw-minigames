package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Every drawn icon the /claim menu asks for exists in the survival pack (else pack players see a missing model). */
class ClaimMenuIconsTest {
    @Test
    void everyIconIsInThePack() throws Exception {
        String src = Files.readString(Path.of("src/main/java/be/dbsdw/minigames/claims/ClaimMenu.java"));
        Matcher m = Pattern.compile("\"(claim_[a-z_]+)\"").matcher(src);
        TreeSet<String> used = new TreeSet<>();
        while (m.find()) {
            String name = m.group(1);
            if (!name.endsWith("_")) {
                used.add(name);
            }
        }
        // map tiles are built from parts: every kind with every edge mask
        for (String kind : List.of("own", "other", "region", "suggest")) {
            for (int mask = 0; mask < 16; mask++) {
                used.add("claim_tile_" + kind + "_" + mask);
                used.add("claim_you_" + kind + "_" + mask);
            }
        }
        assertTrue(used.size() > 20, "found " + used);
        Path pack = Path.of("../survivalpack/assets/dbsdw");
        List<String> missing = used.stream()
                .filter(n -> !Files.isRegularFile(pack.resolve("items/" + n + ".json"))
                        || !Files.isRegularFile(pack.resolve("textures/item/" + n + ".png")))
                .toList();
        assertEquals(List.of(), missing);
    }
}
