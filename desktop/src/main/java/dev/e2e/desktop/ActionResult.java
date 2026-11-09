package dev.e2e.desktop;

import dev.e2e.desktop.json.Json;

import java.util.Map;

/**
 * The typed result of one element/window action command. Carries the
 * protocol {@code disposition} ({@code delivery} + {@code retry}) so callers
 * can see whether the input was proven delivered — the framework never
 * auto-replays an action whose delivery is uncertain.
 */
public record ActionResult(
        String action,
        String delivery,
        String retry,
        Map<String, Object> postState,
        Map<String, Object> raw) {

    static ActionResult parse(Map<String, Object> data) {
        Map<String, Object> disposition = Json.obj(data, "disposition");
        String delivery = disposition == null ? null : Json.str(disposition, "delivery");
        String retry = disposition == null ? null : Json.str(disposition, "retry");
        Map<String, Object> post = Json.obj(data, "post_state");
        return new ActionResult(Json.str(data, "action"), delivery, retry,
                post == null ? Map.of() : post, data);
    }

    /** True when the protocol proves nothing was delivered and retry is safe. */
    public boolean safelyRetryable() {
        return "not_delivered".equals(delivery) && "safe".equals(retry);
    }
}
