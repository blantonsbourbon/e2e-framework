package dev.e2e.desktop;

import dev.e2e.desktop.json.Json;

import java.util.Map;

/**
 * A window descriptor as reported by {@code list-windows} /
 * {@code launch}. Field names follow the CLI payload ({@code id},
 * {@code title}, {@code app_name}, {@code is_focused}, {@code visible},
 * {@code accessible}, {@code minimized}, {@code bounds}).
 */
public record WindowInfo(
        String id,
        String title,
        String appName,
        long pid,
        boolean visible,
        boolean focused,
        boolean accessible,
        boolean minimized,
        Map<String, Object> bounds) {

    static WindowInfo parse(Map<String, Object> w) {
        Boolean focused = Json.bool(w, "is_focused");
        if (focused == null) {
            focused = Json.bool(w, "focused");
        }
        Double pid = Json.num(w, "pid");
        return new WindowInfo(
                Json.str(w, "id"),
                Json.str(w, "title"),
                Json.str(w, "app_name"),
                pid == null ? 0 : pid.longValue(),
                !Boolean.FALSE.equals(Json.bool(w, "visible")),
                Boolean.TRUE.equals(focused),
                !Boolean.FALSE.equals(Json.bool(w, "accessible")),
                Boolean.TRUE.equals(Json.bool(w, "minimized")),
                Json.obj(w, "bounds") == null ? Map.of() : Json.obj(w, "bounds"));
    }
}
