package dev.e2e.core;
/**
 * Adapter diagnostics around resource cleanup. Runs on the owning thread, after business actions
 * have stopped. Use already acquired native resources directly; never initialize a new session.
 * Native operations honor the supplied independent cleanup budget; final coordination release is nonblocking.
 */
public interface CaseLifecycle {
    /** Failure is null on success. Capture evidence while native resources are still available. */
    default void beforeCleanup(CaseScope scope, Throwable failure, TimeoutBudget budget, EvidenceSink evidence) throws Exception {}
    /** Attach artifacts such as video that become available only after resource closure. */
    default void afterCleanup(CaseScope scope, TimeoutBudget budget, EvidenceSink evidence) throws Exception {}
    /**
     * Always invoked after all evidence and resource callbacks, even if their budget expired.
     * Only release nonblocking coordination handles here (for example a desktop file lock).
     * Native cleanup and evidence must use the budgeted hooks above.
     */
    default void release(CaseScope scope) throws Exception {}
}
