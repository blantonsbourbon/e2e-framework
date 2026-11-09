package dev.e2e.junit;

import dev.e2e.core.error.ErrorKind;

import java.time.Instant;
import java.util.List;

/**
 * Immutable record of one case attempt's outcome, emitted to
 * {@link CaseResultListener}s when the lifecycle completes
 * (init → body → failure evidence → bounded cleanup → result).
 *
 * <p>{@link #caseId()} plus {@link #paramKey()} form the stable logical
 * identity; {@link #uniqueId()} distinguishes concrete JUnit invocations;
 * {@link #attempt()} is the 1-based whole-case rerun ordinal assigned by
 * {@link E2eExecution} (always {@code 1} for plain single-pass runs).
 */
public record CaseResult(
        String caseId,
        String paramKey,
        String displayName,
        String uniqueId,
        int attempt,
        Outcome outcome,
        ErrorKind errorKind,
        FailurePhase phase,
        Throwable failure,
        List<Throwable> diagnostics,
        Instant startedAt,
        Instant finishedAt) {

    public enum Outcome {
        PASSED,
        FAILED,
        /** Assumption-based skip or disabled; cleanup still ran. */
        SKIPPED
    }

    /** Which lifecycle phase produced the primary failure. */
    public enum FailurePhase {
        /** Config resolution, environment gate or scope creation failed. */
        INIT,
        /** Test body or user lifecycle methods (@BeforeEach/@AfterEach) failed. */
        BODY,
        /** Only cleanup failed; the body itself passed or was skipped. */
        CLEANUP
    }

    public CaseResult {
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }

    /** Whether this result is a rerun attempt ({@code attempt > 1}). */
    public boolean isRerun() {
        return attempt > 1;
    }

    /**
     * Logical case identity: {@code caseId} or {@code caseId[paramKey]}.
     * Named {@code logicalCaseId} to distinguish it from JUnit's
     * {@link #displayName()} (the rendered invocation name) — this value is
     * the stable key reporters group attempts by, not a display string.
     */
    public String logicalCaseId() {
        return paramKey == null || paramKey.isBlank()
                ? caseId
                : caseId + "[" + paramKey + "]";
    }

    /** Whether the primary failure is classified into the core taxonomy. */
    public boolean hasClassifiedFailure() {
        return failure != null && errorKind != null;
    }
}
