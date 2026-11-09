package dev.e2e.core.error;

import java.util.Map;

/** Missing or unusable runtime environment (binary, desktop session, OS). */
public final class EnvironmentError extends E2eError {

    public EnvironmentError(String message) {
        super(ErrorKind.ENVIRONMENT, message);
    }

    public EnvironmentError(String message, Throwable cause) {
        super(ErrorKind.ENVIRONMENT, message, cause);
    }

    public EnvironmentError(String message, String platformErrorCode, Map<String, String> context) {
        super(ErrorKind.ENVIRONMENT, message, platformErrorCode, context);
    }

    public EnvironmentError(String message, Throwable cause, String platformErrorCode,
                            Map<String, String> context) {
        super(ErrorKind.ENVIRONMENT, message, cause, platformErrorCode, context);
    }
}
