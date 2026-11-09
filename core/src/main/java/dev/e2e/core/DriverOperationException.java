package dev.e2e.core;
import java.util.Map;
public final class DriverOperationException extends E2eException {
    public DriverOperationException(String message) { this(message, null, null, Map.of()); }
    public DriverOperationException(String message, Throwable cause) { this(message, cause, null, Map.of()); }
    public DriverOperationException(String message, Throwable cause, String platformCode, Map<String,String> context) {
        super(ErrorCategory.DRIVER_OPERATION, message, cause, platformCode, context);
    }
}
