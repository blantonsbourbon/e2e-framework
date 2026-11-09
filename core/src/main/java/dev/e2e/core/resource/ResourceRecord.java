package dev.e2e.core.resource;

/**
 * A record of a resource touched by a case. {@code kind} is a coarse category
 * ("browser", "browser-context", "application", "desktop-session", ...),
 * {@code name} a stable identifier, and {@code closeable} the release handle —
 * present for framework-owned resources; may also be present for
 * user-provided ones as an informational handle but is never invoked by the
 * framework for those.
 */
public record ResourceRecord(String kind, String name, Ownership ownership,
                             AutoCloseable closeable) {

    public ResourceRecord {
        if (kind == null || kind.isBlank()) {
            throw new IllegalArgumentException("kind must not be blank");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        if (ownership == null) {
            throw new IllegalArgumentException("ownership must not be null");
        }
    }

    public boolean frameworkOwned() {
        return ownership == Ownership.FRAMEWORK_OWNED;
    }
}
