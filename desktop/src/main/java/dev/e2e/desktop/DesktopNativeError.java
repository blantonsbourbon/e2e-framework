package dev.e2e.desktop;

import com.fasterxml.jackson.databind.JsonNode;

/** Native error, including the evidence required before considering any retry. */
public record DesktopNativeError(String code, String message, String delivery, String retry,
                                 String suggestion, JsonNode recovery, JsonNode details) {
    public DesktopNativeError {
        recovery = recovery == null ? null : recovery.deepCopy();
        details = details == null ? null : details.deepCopy();
    }
    @Override public JsonNode recovery() { return recovery == null ? null : recovery.deepCopy(); }
    @Override public JsonNode details() { return details == null ? null : details.deepCopy(); }
}
