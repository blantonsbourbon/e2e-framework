package dev.e2e.core.step;

/**
 * Receives step and evidence descriptions from a {@code CaseScope}. The core
 * module defines the contract; the JUnit and Allure modules supply the real
 * recorders. All methods are no-op by default so listeners only override what
 * they need. Implementations must not throw — reporting must never mask the
 * primary test outcome.
 */
public interface StepListener {

    default void onStepStarted(Step step) {
    }

    default void onStepFinished(Step step, StepStatus status, Throwable error) {
    }

    default void onEvidence(Evidence evidence) {
    }
}
