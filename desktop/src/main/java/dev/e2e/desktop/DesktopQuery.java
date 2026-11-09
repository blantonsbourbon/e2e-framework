package dev.e2e.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Objects;

/** Immutable conditions; a native snapshot ref is deliberately not a locator. */
public final class DesktopQuery {
    private final String role, name, nativeKind, nativeValue;
    private DesktopQuery(String role, String name, String nativeKind, String nativeValue) {
        this.role = role; this.name = name; this.nativeKind = nativeKind; this.nativeValue = nativeValue;
    }
    public static DesktopQuery role(String role) { return new DesktopQuery(text(role), null, null, null); }
    public static DesktopQuery controlType(DesktopControlType type) { return role(Objects.requireNonNull(type).role()); }
    public static DesktopQuery byAutomationId(String value) { return new DesktopQuery(null, null, null, text(value)); }
    public DesktopQuery automationId(String value) { return new DesktopQuery(role, name, null, text(value)); }
    public DesktopQuery name(String name) { return new DesktopQuery(role, text(name), nativeKind, nativeValue); }
    public DesktopQuery nativeId(String kind, String value) { return new DesktopQuery(role, name, text(kind), text(value)); }
    boolean matches(JsonNode node) {
        return (role == null || role.equals(node.path("role").asText()))
            && (name == null || name.equals(node.path("name").asText()))
            && (nativeValue == null || (node.path("native_id").path("value").isTextual()
                    ? nativeValue.equals(node.path("native_id").path("value").asText())
                        && (nativeKind == null || nativeKind.equals(node.path("native_id").path("kind").asText()))
                    : role != null && name != null));
    }
    static String text(String value) {
        if (Objects.requireNonNull(value).isBlank() || value.startsWith("@"))
            throw new IllegalArgumentException("Expected query condition, not a snapshot ref");
        return value;
    }
    @Override public String toString() { return "role=" + role + ", name=" + name + ", nativeId=" + nativeValue; }
}
