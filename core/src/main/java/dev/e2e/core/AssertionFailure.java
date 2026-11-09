package dev.e2e.core;
import java.util.Map;
/** An AssertionError so JUnit and its official reporting adapters classify it as failed. */
public final class AssertionFailure extends AssertionError implements FrameworkFailure {
    private final String platformCode;
    private final Map<String,String> context;
    public AssertionFailure(String message) { this(message, null, null, Map.of()); }
    public AssertionFailure(String message, Throwable cause, String platformCode, Map<String,String> context) {
        super(message, cause);
        this.platformCode = platformCode;
        this.context = Map.copyOf(context);
    }
    public ErrorCategory category() { return ErrorCategory.ASSERTION; }
    public String platformCode() { return platformCode; }
    public Map<String,String> context() { return context; }
}
