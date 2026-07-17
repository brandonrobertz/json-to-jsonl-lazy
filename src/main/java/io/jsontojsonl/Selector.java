package io.jsontojsonl;

import java.util.ArrayList;
import java.util.List;

/**
 * Parses a jq-style dotted path such as ".data.items[]" or ".items[].name" into a
 * sequence of steps that {@link JsonToJsonlConverter} walks through the input stream
 * without ever materializing the whole document in memory.
 */
public final class Selector {

    public enum StepType { FIELD, ARRAY_WILDCARD }

    public record Step(StepType type, String fieldName) {
        static Step field(String name) {
            return new Step(StepType.FIELD, name);
        }

        static Step wildcard() {
            return new Step(StepType.ARRAY_WILDCARD, null);
        }
    }

    private Selector() {
    }

    public static List<Step> parse(String expr) {
        String s = expr == null ? "" : expr.trim();
        if (s.isEmpty() || s.equals(".") || s.equals(".[]")) {
            List<Step> steps = new ArrayList<>();
            steps.add(Step.wildcard());
            return steps;
        }
        if (s.startsWith(".")) {
            s = s.substring(1);
        }

        List<Step> steps = new ArrayList<>();
        for (String part : s.split("\\.")) {
            if (part.isEmpty()) {
                throw new SelectorException("Invalid selector '" + expr + "': empty path segment");
            }
            String name = part;
            int wildcardCount = 0;
            while (name.endsWith("[]")) {
                wildcardCount++;
                name = name.substring(0, name.length() - 2);
            }
            if (!name.isEmpty()) {
                steps.add(Step.field(name));
            } else if (wildcardCount == 0) {
                throw new SelectorException("Invalid selector '" + expr + "': empty path segment");
            }
            for (int i = 0; i < wildcardCount; i++) {
                steps.add(Step.wildcard());
            }
        }
        if (steps.isEmpty()) {
            steps.add(Step.wildcard());
        }
        return steps;
    }
}
