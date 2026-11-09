package dev.e2e.core.budget;

import java.time.Duration;
import java.util.concurrent.Callable;

/**
 * A single bounded time budget, measured monotonically from creation.
 *
 * <p>Nesting rule: {@link #child(Duration)} derives a budget whose deadline is
 * {@code min(parent remaining, own cap)} — nested calls can never extend or
 * reset the enclosing total. The case-level budget is the root; action and
 * assertion budgets are children of it. Cleanup gets its own independently
 * bounded budget (see {@link TimeoutBudgets}) so it always completes within a
 * fixed cap even after the case budget is spent.
 *
 * <p>Budgets do not preempt running work; they gate when new work may start via
 * {@link #checkActive()}, bound {@link #await(Duration)} sleeps, and bracket
 * {@link #call(Callable)} executions.
 */
public final class TimeoutBudget {

    private final Duration cap;
    private final long deadlineNanos;

    private TimeoutBudget(Duration cap, long deadlineNanos) {
        this.cap = cap;
        this.deadlineNanos = deadlineNanos;
    }

    /** A fresh budget of {@code cap} starting now. Cap must be positive. */
    public static TimeoutBudget bounded(Duration cap) {
        if (cap == null) {
            throw new IllegalArgumentException("cap must not be null");
        }
        if (cap.isNegative() || cap.isZero()) {
            throw new IllegalArgumentException("cap must be positive: " + cap);
        }
        return new TimeoutBudget(cap, System.nanoTime() + cap.toNanos());
    }

    /** The configured cap this budget was created with. */
    public Duration cap() {
        return cap;
    }

    /**
     * A nested budget bounded by {@code min(this budget's remaining time,
     * ownCap)}. The child's deadline can never exceed this budget's deadline.
     */
    public TimeoutBudget child(Duration ownCap) {
        if (ownCap == null) {
            throw new IllegalArgumentException("ownCap must not be null");
        }
        if (ownCap.isNegative() || ownCap.isZero()) {
            throw new IllegalArgumentException("ownCap must be positive: " + ownCap);
        }
        long childDeadline = System.nanoTime() + ownCap.toNanos();
        return new TimeoutBudget(ownCap, Math.min(deadlineNanos, childDeadline));
    }

    /** Time left before this budget's deadline; zero once expired. */
    public Duration remaining() {
        long remaining = deadlineNanos - System.nanoTime();
        return remaining <= 0 ? Duration.ZERO : Duration.ofNanos(remaining);
    }

    public boolean expired() {
        return System.nanoTime() - deadlineNanos >= 0;
    }

    /** @throws BudgetExceededException if this budget is exhausted */
    public void checkActive() {
        if (expired()) {
            throw new BudgetExceededException(cap);
        }
    }

    /**
     * Runs {@code task} on the calling thread, checking the budget before and
     * after. Does not preempt a task that overruns — callers needing hard
     * preemption must enforce it at their own boundary.
     */
    public <T> T call(Callable<T> task) throws Exception {
        checkActive();
        try {
            return task.call();
        } finally {
            checkActive();
        }
    }

    /**
     * Sleeps up to {@code duration}, never beyond this budget's remaining time.
     * Returns normally even if the budget expires during the sleep; use
     * {@link #checkActive()} afterwards to detect exhaustion.
     */
    public void await(Duration duration) throws InterruptedException {
        checkActive();
        long requested = duration == null ? 0 : Math.max(0, duration.toNanos());
        long allowed = Math.min(requested, remaining().toNanos());
        if (allowed <= 0) {
            return;
        }
        long millis = allowed / 1_000_000L;
        int nanos = (int) (allowed % 1_000_000L);
        Thread.sleep(millis, nanos);
    }
}
