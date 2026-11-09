package dev.e2e.desktop.error;

import dev.e2e.core.error.E2eError;
import dev.e2e.core.error.ErrorKind;

import java.util.Map;

/**
 * An observation returned {@code complete: false}: the accessibility read ran
 * out of budget, so absence of a match inside it proves nothing. Distinct from
 * "element not found" — callers must not treat an incomplete tree as an empty
 * one; retake the observation (typically with a larger timeout) instead.
 */
public final class IncompleteObservationError extends E2eError {

    public IncompleteObservationError(String message) {
        super(ErrorKind.DRIVER_OPERATION, message);
    }

    public IncompleteObservationError(String message, String platformErrorCode,
                                      Map<String, String> context) {
        super(ErrorKind.DRIVER_OPERATION, message, platformErrorCode, context);
    }
}
