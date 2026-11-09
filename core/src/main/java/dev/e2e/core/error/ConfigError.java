package dev.e2e.core.error;

import java.util.Map;

/** Invalid or conflicting configuration; always detected before driver init. */
public final class ConfigError extends E2eError {

    public ConfigError(String message) {
        super(ErrorKind.CONFIG, message);
    }

    public ConfigError(String message, Throwable cause) {
        super(ErrorKind.CONFIG, message, cause);
    }

    public ConfigError(String message, String platformErrorCode, Map<String, String> context) {
        super(ErrorKind.CONFIG, message, platformErrorCode, context);
    }

    public ConfigError(String message, Throwable cause, String platformErrorCode,
                       Map<String, String> context) {
        super(ErrorKind.CONFIG, message, cause, platformErrorCode, context);
    }
}
