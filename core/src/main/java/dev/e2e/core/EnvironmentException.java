package dev.e2e.core;
import java.util.Map;
public final class EnvironmentException extends E2eException {
    public EnvironmentException(String message) { this(message, null, null, Map.of()); }
    public EnvironmentException(String message, Throwable cause) { this(message, cause, null, Map.of()); }
    public EnvironmentException(String message, Throwable cause, String platformCode, Map<String,String> context) {
        super(ErrorCategory.ENVIRONMENT, message, cause, platformCode, context);
    }
}
