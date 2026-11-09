package dev.e2e.desktop.error;

import dev.e2e.core.error.E2eError;
import dev.e2e.core.error.ErrorKind;

import java.util.Map;

/**
 * A snapshot ref no longer resolves to a live element: the snapshot was pruned
 * ({@code SNAPSHOT_NOT_FOUND}), the ref key is gone, or the element it named
 * changed or disappeared ({@code STALE_REF}). The prescribed recovery is a
 * fresh observation — never reuse the stale ref.
 */
public final class StaleRefError extends E2eError {

    public StaleRefError(String message) {
        super(ErrorKind.DRIVER_OPERATION, message);
    }

    public StaleRefError(String message, String platformErrorCode,
                         Map<String, String> context) {
        super(ErrorKind.DRIVER_OPERATION, message, platformErrorCode, context);
    }
}
