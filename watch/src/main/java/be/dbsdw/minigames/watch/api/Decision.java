package be.dbsdw.minigames.watch.api;

import java.util.Map;

/** The model's answers, by question id. */
public record Decision(Map<String, Answer> answers, String model) {
    public Decision {
        answers = Map.copyOf(answers);
    }

    public Answer answer(String questionId) {
        Answer a = answers.get(questionId);
        if (a == null) {
            throw new IllegalArgumentException("no answer for " + questionId);
        }
        return a;
    }

    /**
     * One question's answer.
     *
     * @param choice        the most likely option ("true"/"false" for yes/no, "0".. for a score)
     * @param probabilities every option's probability, summing to 1
     */
    public record Answer(String choice, Map<String, Double> probabilities) {
        public Answer {
            probabilities = Map.copyOf(probabilities);
        }

        public double probability(String option) {
            return probabilities.getOrDefault(option, 0.0);
        }

        /** For a yes/no question: the probability of yes. */
        public double yes() {
            return probability("true");
        }

        /** For a score question: the most likely level index. */
        public int level() {
            return Integer.parseInt(choice);
        }

        /** How sure the model is of its choice, from 0 to 1. */
        public double confidence() {
            return probability(choice);
        }
    }
}
