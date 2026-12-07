package be.dbsdw.minigames.watch.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One typed question for the decision model. Make them with the factories:
 * <pre>{@code
 * Question.yesNo("Will this player come back tomorrow?")
 * Question.choice("Which quest fits best?", Map.of("fishing", "calm, by water", "mining", "deep caves"))
 * Question.choice("Which biome?", "forest", "desert", "ocean")
 * Question.score("How frustrated is this player?", "calm", "a bit annoyed", "very frustrated")
 * }</pre>
 * Answer keys: a choice answers with its option names, a score with {@code "0"} (first level) up to
 * {@code "n-1"}, a yes/no question with {@code "true"} and {@code "false"}.
 *
 * @param type         {@code choice}, {@code score} or {@code noul} (yes/no)
 * @param instructions the question, at most 400 characters
 * @param options      choice options: name to description (description may be null); empty for other types
 * @param levels       score levels, lowest first (2 to 10); empty for other types
 */
public record Question(String type, String instructions, Map<String, String> options, List<String> levels) {
    public Question {
        options = options == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(options));
        levels = levels == null ? List.of() : List.copyOf(levels);
    }

    /** A yes/no question ({@code true} / {@code false}). */
    public static Question yesNo(String instructions) {
        return new Question("noul", instructions, null, null);
    }

    /** Pick one of these options; descriptions help the model and may be null. Order is kept. */
    public static Question choice(String instructions, Map<String, String> options) {
        return new Question("choice", instructions, options, null);
    }

    /** Pick one of these options, without descriptions. */
    public static Question choice(String instructions, String... options) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String o : options) {
            map.put(o, null);
        }
        return choice(instructions, map);
    }

    /** A level on an ordered scale, lowest first; the answer keys are "0", "1", ... */
    public static Question score(String instructions, String... levels) {
        return new Question("score", instructions, null, List.of(levels));
    }
}
