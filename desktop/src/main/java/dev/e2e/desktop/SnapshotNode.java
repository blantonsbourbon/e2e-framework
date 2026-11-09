package dev.e2e.desktop;

import dev.e2e.desktop.json.Json;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * One node of an accessibility-tree snapshot. Immutable value object parsed
 * from the {@code tree} payload of a {@code snapshot} result. {@link #parent}
 * is a transient back-reference used for hierarchy queries; it is never part
 * of the serialized form.
 */
public final class SnapshotNode {

    private final String role;
    private final String name;
    private final String value;
    private final String description;
    private final String nativeId;
    private final Set<String> states;
    private final List<String> actions;
    private final String refId;
    private final Integer childrenCount;
    private final boolean subtreeTruncated;
    private final List<SnapshotNode> children;
    private SnapshotNode parent;

    private SnapshotNode(Map<String, Object> node) {
        this.role = Json.str(node, "role");
        this.name = Json.str(node, "name");
        this.value = Json.str(node, "value");
        this.description = Json.str(node, "description");
        this.nativeId = nativeIdOf(node.get("native_id"));
        this.states = statesOf(node.get("states"));
        this.actions = stringsOf(node.get("available_actions") != null
                ? node.get("available_actions") : node.get("actions"));
        this.refId = Json.str(node, "ref_id");
        Double cc = Json.num(node, "children_count");
        this.childrenCount = cc == null ? null : cc.intValue();
        this.subtreeTruncated = Boolean.TRUE.equals(Json.bool(node, "subtree_truncated"));
        List<Object> rawChildren = Json.asList(node.get("children"));
        this.children = new ArrayList<>();
        if (rawChildren != null) {
            for (Object c : rawChildren) {
                Map<String, Object> cm = Json.asObject(c);
                if (cm != null) {
                    SnapshotNode child = new SnapshotNode(cm);
                    child.parent = this;
                    this.children.add(child);
                }
            }
        }
    }

    static SnapshotNode parse(Map<String, Object> node) {
        return new SnapshotNode(node);
    }

    private static String nativeIdOf(Object v) {
        if (v instanceof String s) {
            return s;
        }
        Map<String, Object> m = Json.asObject(v);
        return m == null ? null : Json.str(m, "value");
    }

    private static Set<String> statesOf(Object v) {
        Set<String> out = new LinkedHashSet<>();
        if (v instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof String s) {
                    out.add(s);
                } else if (o instanceof Map<?, ?> m && m.get("name") instanceof String s) {
                    out.add(s);
                }
            }
        } else if (v instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (e.getKey() instanceof String s
                        && !(e.getValue() instanceof Boolean b && !b)) {
                    out.add(s);
                }
            }
        }
        return Set.copyOf(out);
    }

    private static List<String> stringsOf(Object v) {
        List<String> out = new ArrayList<>();
        List<Object> list = Json.asList(v);
        if (list != null) {
            for (Object o : list) {
                if (o instanceof String s) {
                    out.add(s);
                }
            }
        }
        return List.copyOf(out);
    }

    public String role() {
        return role;
    }

    public String name() {
        return name;
    }

    public String value() {
        return value;
    }

    public String description() {
        return description;
    }

    /** UIA/AT-SPI native automation id when the target exposes one, else null. */
    public String nativeId() {
        return nativeId;
    }

    public Set<String> states() {
        return states;
    }

    public boolean hasState(String state) {
        return states.contains(state);
    }

    public List<String> actions() {
        return actions;
    }

    public boolean hasAction(String action) {
        for (String a : actions) {
            if (a.equalsIgnoreCase(action)) {
                return true;
            }
        }
        return false;
    }

    /** Qualified snapshot ref ({@code @<snapshot>:eN}) or null for inert nodes. */
    public String refId() {
        return refId;
    }

    /** True when the node can be targeted by ref actions. */
    public boolean actionable() {
        return refId != null;
    }

    public Integer childrenCount() {
        return childrenCount;
    }

    public boolean subtreeTruncated() {
        return subtreeTruncated;
    }

    public List<SnapshotNode> children() {
        return children;
    }

    public SnapshotNode parent() {
        return parent;
    }

    /** Depth-first collection of every descendant (including this node) matching. */
    public List<SnapshotNode> collect(Predicate<SnapshotNode> predicate) {
        List<SnapshotNode> out = new ArrayList<>();
        collectInto(this, predicate, out);
        return out;
    }

    private static void collectInto(SnapshotNode node, Predicate<SnapshotNode> predicate,
                                    List<SnapshotNode> out) {
        if (predicate.test(node)) {
            out.add(node);
        }
        for (SnapshotNode child : node.children) {
            collectInto(child, predicate, out);
        }
    }

    /** Human-readable one-line description for diagnostics and ambiguity reports. */
    public String describe() {
        StringBuilder sb = new StringBuilder();
        sb.append(role == null ? "?" : role);
        if (name != null) {
            sb.append(" '").append(name).append('\'');
        }
        if (nativeId != null) {
            sb.append(" [id=").append(nativeId).append(']');
        }
        if (refId != null) {
            sb.append(" (").append(refId).append(')');
        }
        return sb.toString();
    }
}
