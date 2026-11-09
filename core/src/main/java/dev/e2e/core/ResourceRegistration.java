package dev.e2e.core;
import java.util.Objects;
/** Ownership of an application is distinct from ownership of its attached driver session. */
public record ResourceRegistration(String name, Ownership ownership, CleanupAction cleanup) {
    public ResourceRegistration {
        if (Objects.requireNonNull(name).isBlank()) throw new IllegalArgumentException("Resource name must be nonblank");
        Objects.requireNonNull(ownership); Objects.requireNonNull(cleanup);
    }
}
