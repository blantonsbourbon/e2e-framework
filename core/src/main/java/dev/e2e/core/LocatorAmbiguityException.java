package dev.e2e.core;
import java.util.Map;
public final class LocatorAmbiguityException extends E2eException {
    public LocatorAmbiguityException(String message) { this(message, null, null, Map.of()); }
    public LocatorAmbiguityException(String message, Throwable cause) { this(message, cause, null, Map.of()); }
    public LocatorAmbiguityException(String message, Throwable cause, String platformCode, Map<String,String> context) {
        super(ErrorCategory.LOCATOR_AMBIGUITY, message, cause, platformCode, context);
    }
}
