package dev.e2e.core.error;

import java.util.Map;

/** A locator query was ambiguous or structurally invalid (e.g. multiple matches). */
public final class LocatorAmbiguityError extends E2eError {

    public LocatorAmbiguityError(String message) {
        super(ErrorKind.LOCATOR_AMBIGUITY, message);
    }

    public LocatorAmbiguityError(String message, Throwable cause) {
        super(ErrorKind.LOCATOR_AMBIGUITY, message, cause);
    }

    public LocatorAmbiguityError(String message, String platformErrorCode,
                                 Map<String, String> context) {
        super(ErrorKind.LOCATOR_AMBIGUITY, message, platformErrorCode, context);
    }

    public LocatorAmbiguityError(String message, Throwable cause, String platformErrorCode,
                                 Map<String, String> context) {
        super(ErrorKind.LOCATOR_AMBIGUITY, message, cause, platformErrorCode, context);
    }
}
