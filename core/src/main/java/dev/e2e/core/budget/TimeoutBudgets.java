package dev.e2e.core.budget;

import dev.e2e.core.config.E2eConfig;

/**
 * Factory for the four explicit timeout budgets of a case, derived from
 * {@link E2eConfig}: action, assertion, case and cleanup.
 *
 * <ul>
 *   <li>{@link #caseBudget()} — the root budget for the whole attempt. Memoized:
 *       repeated calls return the same instance so the total never resets.</li>
 *   <li>{@link #actionBudget()}/{@link #assertionBudget()} — children of the
 *       case budget: {@code min(case remaining, own cap)}.</li>
 *   <li>{@link #cleanupBudget()} — an independent, always-bounded budget created
 *       fresh per call, so cleanup proceeds even after the case budget expired.</li>
 * </ul>
 */
public final class TimeoutBudgets {

    private final E2eConfig config;
    private volatile TimeoutBudget caseBudget;

    private TimeoutBudgets(E2eConfig config) {
        this.config = config;
    }

    public static TimeoutBudgets from(E2eConfig config) {
        return new TimeoutBudgets(config);
    }

    /** Root budget for the whole case attempt; same instance on every call. */
    public TimeoutBudget caseBudget() {
        TimeoutBudget existing = caseBudget;
        if (existing == null) {
            synchronized (this) {
                existing = caseBudget;
                if (existing == null) {
                    existing = TimeoutBudget.bounded(config.caseTimeout());
                    caseBudget = existing;
                }
            }
        }
        return existing;
    }

    /** Action budget nested inside the remaining case budget. */
    public TimeoutBudget actionBudget() {
        return caseBudget().child(config.actionTimeout());
    }

    /** Assertion budget nested inside the remaining case budget. */
    public TimeoutBudget assertionBudget() {
        return caseBudget().child(config.assertionTimeout());
    }

    /**
     * Cleanup budget: bounded by {@code cleanupTimeout}, independent of the
     * case deadline. Always safe to invoke, even after case expiry.
     */
    public TimeoutBudget cleanupBudget() {
        return TimeoutBudget.bounded(config.cleanupTimeout());
    }
}
