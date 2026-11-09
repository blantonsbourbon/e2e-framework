package dev.e2e.core;
import java.util.Map;
import java.util.Objects;
/** Parameters must already be filtered before reaching a reporting implementation. */
public record StepDescription(String id, String name, String parentId, Map<String,String> parameters) {
    public StepDescription {
        if (Objects.requireNonNull(id).isBlank() || Objects.requireNonNull(name).isBlank())
            throw new IllegalArgumentException("Step ID and name must be nonblank");
        parameters = Map.copyOf(parameters);
    }
}
