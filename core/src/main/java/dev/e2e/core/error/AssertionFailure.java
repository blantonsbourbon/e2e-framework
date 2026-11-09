package dev.e2e.core.error;

import java.util.Map;

/**
 * A business assertion did not hold. Named {@code AssertionFailure} rather than
 * {@code AssertionError} to avoid clashing with {@link java.lang.AssertionError}.
 */
public final class AssertionFailure extends E2eError {

    public AssertionFailure(String message) {
        super(ErrorKind.ASSERTION, message);
    }

    public AssertionFailure(String message, Throwable cause) {
        super(ErrorKind.ASSERTION, message, cause);
    }

    public AssertionFailure(String message, String platformErrorCode,
                            Map<String, String> context) {
        super(ErrorKind.ASSERTION, message, platformErrorCode, context);
    }

    public AssertionFailure(String message, Throwable cause, String platformErrorCode,
                            Map<String, String> context) {
        super(ErrorKind.ASSERTION, message, cause, platformErrorCode, context);
    }
}
