package dev.e2e.desktop;

import dev.e2e.core.*;
import java.util.Map;

/** Absence and uniqueness cannot be inferred from a partial accessibility observation. */
public final class DesktopObservationIncompleteException extends E2eException {
    public DesktopObservationIncompleteException(String message, Throwable cause, Map<String,String> context) {
        super(ErrorCategory.DRIVER_OPERATION, message, cause, "INCOMPLETE_OBSERVATION", context);
    }
}
