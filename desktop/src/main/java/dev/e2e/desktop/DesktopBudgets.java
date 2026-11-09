package dev.e2e.desktop;

import dev.e2e.core.budget.TimeoutBudget;
import dev.e2e.core.budget.TimeoutBudgets;

import java.time.Duration;
import java.util.function.Supplier;

/**
 * Budget suppliers threaded from the case scope into desktop operations.
 *
 * <p>Each supplier returns a <em>fresh</em> {@link TimeoutBudget} per call:
 * for case-bound sessions these are {@code min(case remaining, own cap)}
 * children of the shared case budget (spec: 嵌套调用采用剩余预算与自身上限
 * 中的较小值，不层层重置总超时), so every desktop action/assertion is
 * bounded by both its own cap and the remaining case budget. Standalone
 * sessions (no {@code CaseScope}) fall back to independently bounded budgets
 * derived from the configured per-call timeout — the pre-case behaviour.
 */
record DesktopBudgets(Supplier<TimeoutBudget> action,
                      Supplier<TimeoutBudget> assertion) {

    /** Case-nested budgets: action/assertion children of the case budget. */
    static DesktopBudgets of(TimeoutBudgets budgets) {
        return new DesktopBudgets(budgets::actionBudget, budgets::assertionBudget);
    }

    /**
     * Standalone budgets for sessions opened without a case scope: each
     * default is a fresh budget capped at the configured per-call timeout.
     */
    static DesktopBudgets standalone(AgentDesktopConfig config) {
        Duration cap = config.callTimeout() == null
                ? Duration.ofSeconds(30) : config.callTimeout();
        return new DesktopBudgets(() -> TimeoutBudget.bounded(cap),
                () -> TimeoutBudget.bounded(cap));
    }
}
