package dev.e2e.core;
import java.util.Map;
/** Common diagnostics shared by runtime errors and assertion failures. */
public interface FrameworkFailure {
    ErrorCategory category();
    String platformCode();
    Map<String,String> context();
}
