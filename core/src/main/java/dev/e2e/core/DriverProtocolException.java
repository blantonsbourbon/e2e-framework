package dev.e2e.core;
import java.util.Map;
public final class DriverProtocolException extends E2eException {
    public DriverProtocolException(String message) { this(message, null, null, Map.of()); }
    public DriverProtocolException(String message, Throwable cause) { this(message, cause, null, Map.of()); }
    public DriverProtocolException(String message, Throwable cause, String platformCode, Map<String,String> context) {
        super(ErrorCategory.DRIVER_PROTOCOL, message, cause, platformCode, context);
    }
}
