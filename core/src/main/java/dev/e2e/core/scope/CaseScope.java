package dev.e2e.core.scope;

import dev.e2e.core.budget.TimeoutBudget;
import dev.e2e.core.budget.TimeoutBudgets;
import dev.e2e.core.config.CaseOverrides;
import dev.e2e.core.config.ConfigResolver;
import dev.e2e.core.config.E2eConfig;
import dev.e2e.core.resource.ResourceLedger;
import dev.e2e.core.step.Evidence;
import dev.e2e.core.step.Step;
import dev.e2e.core.step.StepListener;
import dev.e2e.core.step.StepStatus;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Per-case scope: the single object a JUnit attempt works against. It owns the
 * frozen {@link E2eConfig} snapshot (resolved and validated before any driver
 * exists), the four timeout budgets, the resource-ownership ledger, and the
 * step/evidence listener fan-out.
 *
 * <p>There is no cross-case global mutable state — every attempt opens its own
 * scope. {@link #close()} releases framework-owned resources under the bounded
 * cleanup budget and is idempotent.
 */
public final class CaseScope implements AutoCloseable {

    private final E2eConfig config;
    private final TimeoutBudgets budgets;
    private final ResourceLedger resources = new ResourceLedger();
    private final List<StepListener> listeners = new CopyOnWriteArrayList<>();
    private volatile boolean closed;

    private CaseScope(E2eConfig config) {
        this.config = config;
        this.budgets = TimeoutBudgets.from(config);
    }

    /** Opens a scope against the standard JVM sources with no overrides. */
    public static CaseScope open() {
        return open(CaseOverrides.empty());
    }

    /** Opens a scope against the standard JVM sources with per-case overrides. */
    public static CaseScope open(CaseOverrides overrides) {
        return open(ConfigResolver.standard(), overrides);
    }

    /**
     * Opens a scope against an explicit resolver. Configuration is resolved,
     * type-checked and conflict-validated here — before any driver session can
     * be created.
     */
    public static CaseScope open(ConfigResolver resolver, CaseOverrides overrides) {
        return new CaseScope(resolver.resolve(overrides));
    }

    /** The frozen, validated configuration snapshot for this case. */
    public E2eConfig config() {
        return config;
    }

    /** Root budget for the whole attempt (memoized — never resets). */
    public TimeoutBudget caseBudget() {
        return budgets.caseBudget();
    }

    /** Action budget: {@code min(case remaining, timeouts.action)}. */
    public TimeoutBudget actionBudget() {
        return budgets.actionBudget();
    }

    /** Assertion budget: {@code min(case remaining, timeouts.assertion)}. */
    public TimeoutBudget assertionBudget() {
        return budgets.assertionBudget();
    }

    /** Cleanup budget: independently bounded by {@code timeouts.cleanup}. */
    public TimeoutBudget cleanupBudget() {
        return budgets.cleanupBudget();
    }

    /**
     * The shared {@link TimeoutBudgets} behind the four budget accessors.
     * Driver modules (e.g. the desktop session factory) use it to derive
     * their own nested action/assertion budgets without resetting the case
     * deadline.
     */
    public TimeoutBudgets timeoutBudgets() {
        return budgets;
    }

    /** Resource-ownership ledger for this case. */
    public ResourceLedger resources() {
        return resources;
    }

    public void addStepListener(StepListener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    /** Starts a step: notifies listeners and returns a handle to finish it. */
    public StepHandle beginStep(Step step) {
        ensureOpen();
        notifyStepStarted(step);
        return new StepHandle(this, step);
    }

    /** Publishes a case-level evidence description to all listeners. */
    public void attachEvidence(Evidence evidence) {
        for (StepListener listener : listeners) {
            try {
                listener.onEvidence(evidence);
            } catch (RuntimeException ignored) {
                // Reporting must never mask the primary outcome.
            }
        }
    }

    void notifyStepFinished(Step step, StepStatus status, Throwable error) {
        for (StepListener listener : listeners) {
            try {
                listener.onStepFinished(step, status, error);
            } catch (RuntimeException ignored) {
                // Reporting must never mask the primary outcome.
            }
        }
    }

    private void notifyStepStarted(Step step) {
        for (StepListener listener : listeners) {
            try {
                listener.onStepStarted(step);
            } catch (RuntimeException ignored) {
                // Reporting must never mask the primary outcome.
            }
        }
    }

    public boolean isClosed() {
        return closed;
    }

    /**
     * Releases framework-owned resources under the bounded cleanup budget.
     * Idempotent. Cleanup failures surface as
     * {@link dev.e2e.core.error.ResourceCleanupError}.
     */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        resources.closeAll(cleanupBudget());
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("CaseScope is closed");
        }
    }
}
