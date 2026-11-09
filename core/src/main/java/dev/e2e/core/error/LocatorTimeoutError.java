package dev.e2e.core.error;

import java.util.Map;

/** A locator or condition wait exceeded its bounded budget. */
public final class LocatorTimeoutError extends E2eError {

    public LocatorTimeoutError(String message) {
        super(ErrorKind.LOCATOR_TIMEOUT, message);
    }

    public LocatorTimeoutError(String message, Throwable cause) {
        super(ErrorKind.LOCATOR_TIMEOUT, message, cause);
    }

    public LocatorTimeoutError(String message, String platformErrorCode,
                               Map<String, String> context) {
        super(ErrorKind.LOCATOR_TIMEOUT, message, platformErrorCode, context);
    }

    public LocatorTimeoutError(String message, Throwable cause, String platformErrorCode,
                               Map<String, String> context) {
        super(ErrorKind.LOCATOR_TIMEOUT, message, cause, platformErrorCode, context);
    }
}
