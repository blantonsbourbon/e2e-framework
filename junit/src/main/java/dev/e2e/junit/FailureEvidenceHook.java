package dev.e2e.junit;

/**
 * Hook invoked when a case fails, <em>before</em> bounded cleanup runs — the
 * point where screenshots, UIA snapshots, action summaries and driver stderr
 * can still be captured from live sessions.
 *
 * <p>Implementations must be best-effort: the extension catches everything a
 * hook throws and records it as a diagnostic so evidence capture can never
 * mask the primary failure.
 */
@FunctionalInterface
public interface FailureEvidenceHook {

    void onFailure(CaseContext context, Throwable failure) throws Exception;
}
