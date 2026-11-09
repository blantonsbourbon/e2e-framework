package dev.e2e.desktop;

import dev.e2e.core.budget.TimeoutBudget;
import dev.e2e.core.error.DriverOperationError;
import dev.e2e.desktop.json.Json;

import java.util.List;
import java.util.Map;

/**
 * A resolved element handle: the qualified snapshot ref plus the node data
 * observed at resolution time. This is a SHORT-LIVED handle — the ref names
 * one snapshot observation and stops being meaningful as soon as the UI
 * changes; a stale ref surfaces as {@code StaleRefError}, never as a silent
 * re-target.
 *
 * <p>Refs are never locators: to interact repeatedly, keep the {@link Locator}
 * that produced this element — it re-resolves against a fresh snapshot on
 * every call. Prefer {@code locator.click(...)} style APIs; the convenience
 * action methods here perform exactly one ref action for callers that already
 * hold a fresh handle.
 */
public final class UiElement {

    private final DesktopWindow window;
    private final String snapshotId;
    private final SnapshotNode node;

    UiElement(DesktopWindow window, String snapshotId, SnapshotNode node) {
        this.window = window;
        this.snapshotId = snapshotId;
        this.node = node;
    }

    public DesktopWindow window() {
        return window;
    }

    /** Qualified ref ({@code @<snapshot>:eN}) valid only within this snapshot's lifetime. */
    public String refId() {
        return node.refId();
    }

    public String snapshotId() {
        return snapshotId;
    }

    /** Node fields as observed at resolution time (may be stale — re-resolve). */
    public SnapshotNode node() {
        return node;
    }

    public String role() {
        return node.role();
    }

    public String name() {
        return node.name();
    }

    public String value() {
        return node.value();
    }

    public String nativeId() {
        return node.nativeId();
    }

    public boolean hasState(String state) {
        return node.hasState(state);
    }

    @Override
    public String toString() {
        return "UiElement[" + node.describe() + ", snapshot=" + snapshotId + "]";
    }

    // ---------- single-shot ref actions ----------

    /** One {@code click} against this handle's ref; no re-resolution, no replay. */
    public ActionResult click() {
        return act("click", List.of());
    }

    /** One {@code set-value} against this handle's ref. */
    public ActionResult setText(String text) {
        return act("set-value", List.of(text));
    }

    /** One {@code select} against this handle's ref. */
    public ActionResult select(String option) {
        return act("select", List.of(option));
    }

    /** One {@code check} against this handle's ref. */
    public ActionResult check() {
        return act("check", List.of());
    }

    /** One {@code expand} against this handle's ref. */
    public ActionResult expand() {
        return act("expand", List.of());
    }

    ActionResult act(String command, List<String> extraArgs) {
        if (node.refId() == null) {
            throw new DriverOperationError(
                    command + " target has no actionable ref: " + node.describe(),
                    "NO_ACTIONABLE_REF",
                    Map.of("role", String.valueOf(node.role()),
                            "name", String.valueOf(node.name())));
        }
        List<String> args = new java.util.ArrayList<>();
        args.add(command);
        args.add(node.refId());
        args.addAll(extraArgs);
        String scope = command + " " + node.describe();
        try {
            CommandResult result = window.app().client().execute(args,
                    TimeoutBudget.bounded(window.app().defaultBudget()));
            return ActionResult.parse(result.data());
        } catch (DriverOperationError e) {
            throw DesktopErrors.map(e, scope);
        }
    }

    // ---------- live property reads (the CLI re-identifies the ref each call) ----------

    /**
     * Reads one property ({@code text|value|title|bounds|role|states}) from the
     * live element. Each call re-identifies the ref, so it observes current
     * state — but a changed element may surface as {@code StaleRefError}.
     */
    public Object get(String property, TimeoutBudget budget) {
        requireRef("get");
        List<String> args = List.of("get", node.refId(), "--property", property);
        try {
            CommandResult result = window.app().client().execute(args, budget);
            return DesktopWindow.readProperty(result.data(), property);
        } catch (DriverOperationError e) {
            throw DesktopErrors.map(e, "get " + property + " " + node.describe());
        }
    }

    /** Checks one boolean state ({@code visible|enabled|checked|focused|expanded|selected}). */
    public boolean is(String property, TimeoutBudget budget) {
        requireRef("is");
        List<String> args = List.of("is", node.refId(), "--property", property);
        try {
            CommandResult result = window.app().client().execute(args, budget);
            Object v = DesktopWindow.readProperty(result.data(), property);
            if (v instanceof Boolean b) {
                return b;
            }
            if (v instanceof String s) {
                return Boolean.parseBoolean(s);
            }
            return false;
        } catch (DriverOperationError e) {
            throw DesktopErrors.map(e, "is " + property + " " + node.describe());
        }
    }

    public String value(TimeoutBudget budget) {
        Object v = get("value", budget);
        return v == null ? null : String.valueOf(v);
    }

    /** Polling assertions over this handle's live reads. */
    public Expectation expect() {
        return new Expectation(this);
    }

    private void requireRef(String command) {
        if (node.refId() == null) {
            throw new DriverOperationError(
                    command + " target has no ref: " + node.describe(),
                    "NO_ACTIONABLE_REF",
                    Map.of("role", String.valueOf(node.role())));
        }
    }

    /** Parses a {@code states} list payload into a set of state tokens. */
    static java.util.Set<String> statesOf(Object v) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        List<Object> list = Json.asList(v);
        if (list != null) {
            for (Object o : list) {
                if (o instanceof String s) {
                    out.add(s);
                }
            }
        }
        return out;
    }
}
