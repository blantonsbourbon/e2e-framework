package dev.e2e.core.resource;

import dev.e2e.core.budget.BudgetExceededException;
import dev.e2e.core.budget.TimeoutBudget;
import dev.e2e.core.error.ResourceCleanupError;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Per-case registry of resource-ownership records. Distinguishes
 * framework-owned resources (browsers, contexts, launched apps — released
 * automatically) from user-provided ones (attached apps, external sessions —
 * never auto-closed).
 *
 * <p>{@link #closeAll(TimeoutBudget)} releases every framework-owned resource
 * that has a close handle, bounded by the supplied cleanup budget. It continues
 * past individual failures and aggregates them into a
 * {@link ResourceCleanupError}; an exhausted budget stops further work and is
 * reported the same way. User-provided records are never closed and remain in
 * the ledger for reporting.
 */
public final class ResourceLedger {

    private final List<ResourceRecord> records =
            Collections.synchronizedList(new ArrayList<>());

    public void register(ResourceRecord record) {
        records.add(record);
    }

    public void registerFrameworkOwned(String kind, String name, AutoCloseable closeable) {
        register(new ResourceRecord(kind, name, Ownership.FRAMEWORK_OWNED, closeable));
    }

    /**
     * Records a user-provided resource (attached app, external session,
     * pre-existing fixture handle) for ownership reporting. User-provided
     * records are <b>never</b> auto-closed by {@link #closeAll} — this is
     * the public API for consumers integrating externally-owned resources
     * into the case ledger; the 3-arg overload additionally keeps an
     * optional close handle for explicit (non-automatic) cleanup.
     */
    public void registerUserProvided(String kind, String name) {
        register(new ResourceRecord(kind, name, Ownership.USER_PROVIDED, null));
    }

    /** As {@link #registerUserProvided(String, String)} with a close handle. */
    public void registerUserProvided(String kind, String name, AutoCloseable handle) {
        register(new ResourceRecord(kind, name, Ownership.USER_PROVIDED, handle));
    }

    /** Unmodifiable snapshot of all records, in registration order. */
    public List<ResourceRecord> snapshot() {
        synchronized (records) {
            return List.copyOf(records);
        }
    }

    public boolean isEmpty() {
        return records.isEmpty();
    }

    /**
     * Closes every framework-owned record that has a close handle, in
     * registration order, bounded by {@code budget}. Attempted records are
     * removed from the ledger; user-provided records are untouched.
     *
     * @throws ResourceCleanupError if any close failed or the budget ran out
     */
    public void closeAll(TimeoutBudget budget) {
        List<ResourceRecord> toClose;
        synchronized (records) {
            toClose = records.stream()
                    .filter(r -> r.frameworkOwned() && r.closeable() != null)
                    .toList();
            if (toClose.isEmpty()) {
                return;
            }
        }

        List<Throwable> failures = new ArrayList<>();
        boolean budgetExhausted = false;
        for (ResourceRecord record : toClose) {
            try {
                budget.checkActive();
            } catch (BudgetExceededException e) {
                failures.add(e);
                budgetExhausted = true;
                break;
            }
            try {
                record.closeable().close();
            } catch (Throwable t) {
                failures.add(t);
            } finally {
                remove(record);
            }
        }

        if (!failures.isEmpty()) {
            ResourceCleanupError error = new ResourceCleanupError(
                    "Failed to release " + failures.size() + " framework-owned resource(s)"
                            + (budgetExhausted ? " (cleanup budget exhausted)" : ""));
            for (Throwable t : failures) {
                error.addSuppressed(t);
            }
            throw error;
        }
    }

    private void remove(ResourceRecord record) {
        synchronized (records) {
            records.remove(record);
        }
    }
}
