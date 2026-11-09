package dev.e2e.desktop;

import dev.e2e.desktop.error.IncompleteObservationError;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Required-field validation for {@link Snapshot}: a payload missing the
 * {@code complete} flag or the {@code tree} object is an incomplete
 * observation — never a "complete, empty" tree (spec: 缺失必填字段必须拒绝,
 * 不完整观测 ≠ 无数据).
 */
class SnapshotTest {

    @Test
    void explicitCompleteWithTreeIsComplete() {
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("snapshot_id", "s1");
        data.put("complete", true);
        data.put("tree", Map.of("role", "window", "name", "W", "children", java.util.List.of()));
        Snapshot s = new Snapshot(data);
        assertTrue(s.complete());
        assertDoesNotThrow(s::requireComplete);
        assertNotNull(s.root());
    }

    @Test
    void missingCompleteFlagIsIncomplete() {
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("snapshot_id", "s1");
        data.put("tree", Map.of("role", "window"));
        Snapshot s = new Snapshot(data);
        assertFalse(s.complete(), "absent 'complete' must not default to true");
        assertThrows(IncompleteObservationError.class, s::requireComplete);
    }

    @Test
    void missingTreeIsIncompleteEvenWhenCompleteTrue() {
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("snapshot_id", "s1");
        data.put("complete", true);
        // no "tree" key at all
        Snapshot s = new Snapshot(data);
        assertFalse(s.complete(), "missing required 'tree' is not a complete observation");
        assertNull(s.root());
        assertThrows(IncompleteObservationError.class, s::requireComplete);
    }

    @Test
    void explicitIncompleteStaysIncomplete() {
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("snapshot_id", "s1");
        data.put("complete", false);
        data.put("tree", Map.of("role", "window"));
        Snapshot s = new Snapshot(data);
        assertFalse(s.complete());
        assertThrows(IncompleteObservationError.class, s::requireComplete);
    }
}
