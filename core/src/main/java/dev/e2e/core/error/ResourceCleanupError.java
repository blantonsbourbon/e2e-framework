package dev.e2e.core.error;

import java.util.Map;

/**
 * Releasing framework-owned resources failed during bounded cleanup. Individual
 * close failures are attached via {@link #addSuppressed(Throwable)}.
 */
public final class ResourceCleanupError extends E2eError {

    public ResourceCleanupError(String message) {
        super(ErrorKind.RESOURCE_CLEANUP, message);
    }

    public ResourceCleanupError(String message, Throwable cause) {
        super(ErrorKind.RESOURCE_CLEANUP, message, cause);
    }

    public ResourceCleanupError(String message, String platformErrorCode,
                                Map<String, String> context) {
        super(ErrorKind.RESOURCE_CLEANUP, message, platformErrorCode, context);
    }

    public ResourceCleanupError(String message, Throwable cause, String platformErrorCode,
                                Map<String, String> context) {
        super(ErrorKind.RESOURCE_CLEANUP, message, cause, platformErrorCode, context);
    }
}
