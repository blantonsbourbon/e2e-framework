package dev.e2e.core.error;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Base type for every framework error. Preserves the original {@code cause},
 * an optional platform/vendor error code (e.g. a driver protocol code), and a
 * structured, immutable context map — never just a message string.
 */
public abstract class E2eError extends RuntimeException {

    private final ErrorKind kind;
    private final String platformErrorCode;
    private final Map<String, String> context;

    protected E2eError(ErrorKind kind, String message) {
        this(kind, message, null, null, null);
    }

    protected E2eError(ErrorKind kind, String message, Throwable cause) {
        this(kind, message, cause, null, null);
    }

    protected E2eError(ErrorKind kind, String message, String platformErrorCode,
                       Map<String, String> context) {
        this(kind, message, null, platformErrorCode, context);
    }

    protected E2eError(ErrorKind kind, String message, Throwable cause,
                       String platformErrorCode, Map<String, String> context) {
        super(message, cause);
        this.kind = kind;
        this.platformErrorCode = platformErrorCode;
        this.context = context == null || context.isEmpty()
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(context));
    }

    public ErrorKind kind() {
        return kind;
    }

    /** Platform/vendor error code when the failure originated below the framework. */
    public String platformErrorCode() {
        return platformErrorCode;
    }

    /** Structured context (key/value pairs) describing where and why it failed. */
    public Map<String, String> context() {
        return context;
    }
}
