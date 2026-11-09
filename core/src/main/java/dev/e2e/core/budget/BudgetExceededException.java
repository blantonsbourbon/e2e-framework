package dev.e2e.core.budget;

import java.time.Duration;

/**
 * Thrown when work is attempted on an already-exhausted {@link TimeoutBudget}.
 * Not part of the {@code E2eError} taxonomy: budget exhaustion is a control-flow
 * signal that driver modules translate into the appropriate error kind
 * (e.g. {@code LOCATOR_TIMEOUT}).
 */
public class BudgetExceededException extends RuntimeException {

    private final Duration budget;

    public BudgetExceededException(Duration budget) {
        super("Timeout budget of " + budget + " has been exhausted");
        this.budget = budget;
    }

    /** The configured cap of the exhausted budget. */
    public Duration budget() {
        return budget;
    }
}
