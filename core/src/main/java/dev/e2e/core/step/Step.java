package dev.e2e.core.step;

import java.util.Map;

/**
 * Description of a business step inside a case. Core only defines the
 * description; JUnit/Allure modules implement recording via
 * {@link StepListener}.
 */
public interface Step {

    /** Stable, human-readable step name (e.g. "login", "checkout"). */
    String name();

    /** Longer description; defaults to {@link #name()}. */
    default String description() {
        return name();
    }

    /** Structured step parameters; must already be sanitized by the caller. */
    default Map<String, Object> parameters() {
        return Map.of();
    }

    static Step of(String name) {
        return new SimpleStep(name, Map.of());
    }

    static Step of(String name, Map<String, Object> parameters) {
        return new SimpleStep(name, parameters);
    }

    /** Minimal immutable {@link Step} implementation. */
    record SimpleStep(String name, Map<String, Object> parameters) implements Step {
        public SimpleStep {
            parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
        }
    }
}
