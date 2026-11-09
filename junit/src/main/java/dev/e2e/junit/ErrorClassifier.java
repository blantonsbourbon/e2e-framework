package dev.e2e.junit;

import dev.e2e.core.budget.BudgetExceededException;
import dev.e2e.core.error.E2eError;
import dev.e2e.core.error.ErrorKind;
import org.opentest4j.TestAbortedException;

/**
 * Maps a thrown failure to the core {@link ErrorKind} taxonomy. This is the
 * classification data recorded on every {@link CaseResult}; the Allure
 * module later maps kinds to report statuses (assertion → failed,
 * driver/env/protocol → broken, assumption skip → skipped).
 */
public final class ErrorClassifier {

    private ErrorClassifier() {
    }

    /**
     * Classifies {@code failure} into an {@link ErrorKind}, or {@code null}
     * when the throwable is not a recognized framework failure (e.g. an
     * arbitrary user exception). {@code null} means "unclassified": reporters
     * should treat it as a generic broken failure while preserving the
     * original throwable.
     */
    public static ErrorKind classify(Throwable failure) {
        if (failure == null) {
            return null;
        }
        if (failure instanceof E2eError e2e) {
            return e2e.kind();
        }
        if (failure instanceof AssertionError) {
            // Covers JUnit/assertj/opentest4j AssertionFailedError and the
            // framework's own AssertionFailure (already handled above).
            return ErrorKind.ASSERTION;
        }
        if (failure instanceof BudgetExceededException) {
            // Budget exhaustion is control flow; drivers translate it into
            // the precise kind. At the case boundary the closest public kind
            // is a bounded-wait timeout.
            return ErrorKind.LOCATOR_TIMEOUT;
        }
        if (failure instanceof TestAbortedException) {
            return null; // assumption skips are SKIPPED outcomes, not failures
        }
        return null;
    }
}
