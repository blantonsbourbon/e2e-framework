package dev.e2e.core;
import java.util.Map;
public final class ConfigException extends E2eException {
    public ConfigException(String message) { this(message, null, null, Map.of()); }
    public ConfigException(String message, Throwable cause) { this(message, cause, null, Map.of()); }
    public ConfigException(String message, Throwable cause, String platformCode, Map<String,String> context) {
        super(ErrorCategory.CONFIG, message, cause, platformCode, context);
    }
}
