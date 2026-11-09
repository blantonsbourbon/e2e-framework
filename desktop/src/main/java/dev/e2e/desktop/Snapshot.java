package dev.e2e.desktop;

import dev.e2e.desktop.error.IncompleteObservationError;
import dev.e2e.desktop.json.Json;

import java.util.Map;

/**
 * One observation of a window's accessibility tree: the snapshot id that owns
 * its refs, completeness flags, and the parsed {@link SnapshotNode} root.
 *
 * <p>{@link #complete()} {@code false} means the read ran out of budget —
 * absence inside it proves nothing. A payload missing the required
 * {@code complete} flag or {@code tree} object is treated the same way
 * (incomplete, never "complete and empty"). {@link #requireComplete()}
 * turns that into the distinct {@link IncompleteObservationError}; "element
 * not found" is a different outcome and must not be conflated with it.
 */
public final class Snapshot {

    private final String snapshotId;
    private final String app;
    private final String windowId;
    private final String windowTitle;
    private final boolean complete;
    private final Boolean truncated;
    private final Long nodesObserved;
    private final long refCount;
    private final SnapshotNode root;
    private final Map<String, Object> data;

    Snapshot(Map<String, Object> data) {
        this.data = data;
        this.snapshotId = Json.str(data, "snapshot_id");
        this.app = Json.str(data, "app");
        Map<String, Object> window = Json.obj(data, "window");
        this.windowId = window == null ? null : Json.str(window, "id");
        this.windowTitle = window == null ? null : Json.str(window, "title");
        Map<String, Object> tree = Json.obj(data, "tree");
        // Required-field rule (spec: 缺失必填字段必须拒绝, 不完整观测 ≠ 无数据):
        // a payload without an explicit `complete: true` AND a `tree` object
        // is an INCOMPLETE observation — absence inside it proves nothing.
        // It is never silently upgraded to "complete with an empty tree".
        this.complete = Boolean.TRUE.equals(Json.bool(data, "complete"))
                && tree != null;
        this.truncated = Json.bool(data, "truncated");
        Double n = Json.num(data, "nodes_observed");
        this.nodesObserved = n == null ? null : n.longValue();
        Double rc = Json.num(data, "ref_count");
        this.refCount = rc == null ? 0 : rc.longValue();
        this.root = tree == null ? null : SnapshotNode.parse(tree);
    }

    public String snapshotId() {
        return snapshotId;
    }

    public String app() {
        return app;
    }

    public String windowId() {
        return windowId;
    }

    public String windowTitle() {
        return windowTitle;
    }

    public boolean complete() {
        return complete;
    }

    public Boolean truncated() {
        return truncated;
    }

    public Long nodesObserved() {
        return nodesObserved;
    }

    public long refCount() {
        return refCount;
    }

    /** Root of the observed tree; may be null on degenerate payloads. */
    public SnapshotNode root() {
        return root;
    }

    /** Raw {@code data} object for diagnostics. */
    public Map<String, Object> raw() {
        return data;
    }

    /**
     * @throws IncompleteObservationError when the observation ran out of budget
     *         ({@code complete: false}) — callers must not read absence into it.
     */
    public Snapshot requireComplete() {
        if (!complete) {
            throw new IncompleteObservationError(
                    "snapshot " + snapshotId + " of window '" + windowTitle + "' is incomplete"
                            + " (nodes_observed=" + nodesObserved + ")",
                    "INCOMPLETE_OBSERVATION",
                    java.util.Map.of("snapshotId", String.valueOf(snapshotId),
                            "windowId", String.valueOf(windowId),
                            "nodesObserved", String.valueOf(nodesObserved)));
        }
        return this;
    }
}
