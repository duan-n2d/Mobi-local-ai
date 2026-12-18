package dev.duann2d.mobilocalai;

import java.util.List;

/** ChatML for the three bundled Qwen3 catalog entries. No model-agnostic template claim. */
final class PromptFormatter {
    static final int MAX_MESSAGE = 1200;
    static final class Turn {
        final String user, assistant;
        Turn(String user, String assistant) { this.user = user; this.assistant = assistant; }
    }
    static String sanitize(String value) {
        return value.replace("<|", "‹|").replace("|>", "|›")
                .replace("<think>", "‹think›").replace("</think>", "‹/think›");
    }
    static String format(List<Turn> history, String question) {
        if (question.trim().isEmpty() || question.length() > MAX_MESSAGE)
            throw new IllegalArgumentException("Enter 1–1200 characters.");
        StringBuilder prompt = new StringBuilder("<|im_start|>system\nYou are a private on-device assistant. Answer in the user's language. If uncertain, say so.<|im_end|>\n");
        int budget = 2500 - question.length();
        int start = history.size();
        for (int i = history.size() - 1; i >= 0 && history.size() - i <= 4; i--) {
            Turn turn = history.get(i);
            int cost = turn.user.length() + turn.assistant.length() + 60;
            if (cost > budget) break;
            budget -= cost;
            start = i;
        }
        for (int i = start; i < history.size(); i++) {
            Turn t = history.get(i);
            prompt.append("<|im_start|>user\n").append(sanitize(t.user)).append("<|im_end|>\n");
            prompt.append("<|im_start|>assistant\n").append(sanitize(t.assistant)).append("<|im_end|>\n");
        }
        return prompt.append("<|im_start|>user\n").append(sanitize(question))
                .append("<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n").toString();
    }
}
