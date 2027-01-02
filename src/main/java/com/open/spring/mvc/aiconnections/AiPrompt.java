package com.open.spring.mvc.aiconnections;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.time.Duration;

/**
 * A text-generation request, independent of the provider and of whose credentials may be used.
 * houseTimeout is how long somebody waits for the house model, when that isn't timeout.
 * answerTokens is the most the school's Groq key may think and write for a page; 0 for everything else.
 */
public record AiPrompt(Kind kind, String text, int hackCount, String instruction, List<Turn> history,
        Map<String, Object> responseSchema, Duration timeout, Double temperature, Duration houseTimeout,
        int answerTokens) {
    public enum Kind { GRADING, RUBRIC, JSON, TEXT, CHAT }
    public record Turn(boolean assistant, String text) {}

    public static AiPrompt grading(String text, int hackCount) {
        return new AiPrompt(Kind.GRADING, text, hackCount, "", List.of(), Map.of(),
                Duration.ofSeconds(15), 0.2);
    }

    public static AiPrompt rubric(String text) {
        return new AiPrompt(Kind.RUBRIC, text, 0, "", List.of(), Map.of(),
                Duration.ofSeconds(20), 0.3);
    }

    public static AiPrompt json(String text) {
        return json(text, Map.of());
    }

    public static AiPrompt json(String text, Map<String, Object> schema) {
        return new AiPrompt(Kind.JSON, text, 0, "", List.of(), schema,
                schema.isEmpty() ? Duration.ofSeconds(15) : Duration.ofSeconds(60),
                schema.isEmpty() ? 0.2 : 0.1);
    }

    public static AiPrompt text(String text) {
        return new AiPrompt(Kind.TEXT, text, 0, "", List.of(), Map.of(),
                Duration.ofSeconds(15), null);
    }

    public static AiPrompt chat(String instruction, List<Turn> history, String question) {
        return new AiPrompt(Kind.CHAT, question, 0, instruction, List.copyOf(history), Map.of(),
                Duration.ofSeconds(30), 0.4);
    }

    /** A prompt whose house timeout is its timeout, with no limit of its own on the answer. */
    public AiPrompt(Kind kind, String text, int hackCount, String instruction, List<Turn> history,
            Map<String, Object> responseSchema, Duration timeout, Double temperature) {
        this(kind, text, hackCount, instruction, history, responseSchema, timeout, temperature, timeout, 0);
    }

    /** This prompt as the house gets it. */
    AiPrompt forHouse() {
        return houseTimeout.equals(timeout) ? this
                : new AiPrompt(kind, text, hackCount, instruction, history, responseSchema, houseTimeout, temperature);
    }

    boolean json() {
        return kind == Kind.GRADING || kind == Kind.JSON;
    }

    double houseTemperature() {
        return switch (kind) {
            case CHAT -> 0.4;
            case RUBRIC -> 0.2;
            case JSON -> responseSchema.isEmpty() ? 0.2 : 0.1;
            default -> 0.2;
        };
    }

    List<Map<String, String>> messages(String system) {
        List<Map<String, String>> messages = new ArrayList<>();
        if (!system.isBlank()) messages.add(Map.of("role", "system", "content", system));
        for (Turn turn : history) {
            messages.add(Map.of("role", turn.assistant() ? "assistant" : "user", "content", turn.text()));
        }
        messages.add(Map.of("role", "user", "content", text));
        return messages;
    }

    @Override public String toString() {
        return "AiPrompt[" + kind + ", content redacted]";
    }
}
