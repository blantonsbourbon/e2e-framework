package dev.e2e.core;
import java.util.Map;
import java.util.Objects;
public abstract class E2eException extends RuntimeException implements FrameworkFailure {
    private final ErrorCategory category;
    private final String platformCode;
    private final Map<String,String> context;
    protected E2eException(ErrorCategory category, String message, Throwable cause, String platformCode, Map<String,String> context) {
        super(message, cause);
        this.category = Objects.requireNonNull(category);
        this.platformCode = platformCode;
        this.context = Map.copyOf(context);
    }
    public final ErrorCategory category() { return category; }
    public final String platformCode() { return platformCode; }
    public final Map<String,String> context() { return context; }
}
