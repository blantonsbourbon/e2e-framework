package dev.e2e.desktop;

import com.fasterxml.jackson.databind.JsonNode;

/** A validated success envelope; command-specific readers validate data's own schema. */
public record DesktopCommandResult(String command, JsonNode data, DesktopProcessOutput output) {
    public DesktopCommandResult { data = data.deepCopy(); }
    @Override public JsonNode data() { return data.deepCopy(); }
}
