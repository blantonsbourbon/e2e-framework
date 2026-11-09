package dev.e2e.core;
import java.util.Map;
public final class ResourceCleanupException extends E2eException {
    public ResourceCleanupException(String message) { this(message, null, null, Map.of()); }
    public ResourceCleanupException(String message, Throwable cause) { this(message, cause, null, Map.of()); }
    public ResourceCleanupException(String message, Throwable cause, String platformCode, Map<String,String> context) {
        super(ErrorCategory.RESOURCE_CLEANUP, message, cause, platformCode, context);
    }
}
