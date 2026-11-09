package dev.e2e.core;
import java.util.Map;
public final class LocatorTimeoutException extends E2eException {
    public LocatorTimeoutException(String message) { this(message, null, null, Map.of()); }
    public LocatorTimeoutException(String message, Throwable cause) { this(message, cause, null, Map.of()); }
    public LocatorTimeoutException(String message, Throwable cause, String platformCode, Map<String,String> context) {
        super(ErrorCategory.LOCATOR_TIMEOUT, message, cause, platformCode, context);
    }
}
