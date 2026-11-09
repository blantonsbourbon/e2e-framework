package dev.e2e.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import dev.e2e.core.*;
import java.util.*;

/** An exact window within one process instance, independent of its mutable title. */
public final class DesktopWindow {
    private final DesktopSession session;
    private final DesktopApplication application;
    private final String id;
    private final Integer maxDepth;
    DesktopWindow(DesktopSession session, DesktopApplication application, String id) {
        this(session, application, id, null);
    }
    private DesktopWindow(DesktopSession session, DesktopApplication application, String id, Integer maxDepth) {
        this.session = session; this.application = application; this.id = id; this.maxDepth = maxDepth;
    }
    /** Returns a query view with a native depth cap. Truncated observations always fail closed. */
    public DesktopWindow withMaxDepth(int depth) {
        if (depth < 1 || depth > 50) throw new IllegalArgumentException("Observation depth must be between 1 and 50");
        return new DesktopWindow(session, application, id, depth);
    }
    public String id() { return id; }
    public DesktopApplication application() { return application; }
    public DesktopLocator locator(DesktopQuery query) { return new DesktopLocator(this, List.of(Objects.requireNonNull(query))); }
    DesktopSession session() { return session; }
    JsonNode snapshot(TimeoutBudget budget) {
        List<String> args = new ArrayList<>(List.of("--app", application.name(), "--window-id", id,
                "--timeout-ms", Long.toString(Math.max(1, budget.requireRemaining("snapshot").toMillis()))));
        if (maxDepth != null) args.addAll(List.of("--max-depth", maxDepth.toString()));
        JsonNode data = session.execute("snapshot", args, budget);
        if (!id.equals(data.path("window").path("id").asText()) || !application.identityMatches(data.path("window")))
            throw new DesktopStaleReferenceException("Snapshot window/process identity changed", null, "STALE_WINDOW", Map.of("windowId", id));
        String snapshotId = DesktopSession.requiredText(data, "snapshot_id");
        if (!application.name().equals(DesktopSession.requiredText(data, "app")))
            throw new DriverProtocolException("Snapshot belongs to another application");
        if (!data.path("complete").isBoolean() || !data.path("tree").isObject()
                || data.has("identity_unproven") && !data.path("identity_unproven").isBoolean())
            throw new DriverProtocolException("Invalid snapshot shape");
        if (!data.path("complete").booleanValue() || truncated(data.path("tree")))
            throw new DesktopObservationIncompleteException("Desktop snapshot is incomplete", null, Map.of("windowId", id));
        if (data.path("identity_unproven").asBoolean())
            throw new LocatorAmbiguityException("Snapshot cannot prove unique element identities", null,
                    "AMBIGUOUS_TARGET", Map.of("kind", "identity_not_unique", "windowId", id));
        validateTree(data.path("tree"), snapshotId);
        return data;
    }
    private static void validateTree(JsonNode node, String snapshotId) {
        DesktopSession.requiredText(node, "role");
        if (node.has("children") && !node.path("children").isArray())
            throw new DriverProtocolException("Snapshot children must be an array");
        if (node.has("ref_id") && !node.path("ref_id").isNull()) {
            String ref = DesktopSession.requiredText(node, "ref_id");
            if (!ref.matches("@" + java.util.regex.Pattern.quote(snapshotId) + ":e[0-9]+"))
                throw new DriverProtocolException("Snapshot ref does not belong to this observation");
        }
        if (node.has("native_id") && !node.path("native_id").isNull()) {
            DesktopSession.requiredText(node.path("native_id"), "kind");
            DesktopSession.requiredText(node.path("native_id"), "value");
        }
        for (JsonNode child : node.path("children")) validateTree(child, snapshotId);
    }
    private static boolean truncated(JsonNode node) {
        if (node.path("subtree_truncated").asBoolean()) return true;
        if (node.has("children_count")) {
            JsonNode count = node.path("children_count");
            if (!count.isIntegralNumber() || !count.canConvertToLong() || count.longValue() < 0)
                throw new DriverProtocolException("Invalid snapshot children_count");
            if (count.longValue() > node.path("children").size()) return true;
        }
        for (JsonNode child : node.path("children")) if (truncated(child)) return true;
        return false;
    }
}
