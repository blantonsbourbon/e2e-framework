package dev.e2e.allure;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import dev.e2e.core.Privacy;
import java.util.*;

/** Scrubs the entire official model, including runtime API fields and nested fixtures, before serialization. */
final class ReportPrivacy {
    private static final ObjectMapper JSON = new ObjectMapper();
    private ReportPrivacy() {}
    static <T> T sanitize(T model, Class<T> type, Privacy privacy) {
        JsonNode node = JSON.valueToTree(model);
        scrub(node, privacy);
        return JSON.convertValue(node, type);
    }
    private static void scrub(JsonNode node, Privacy privacy) {
        if (node instanceof ObjectNode object) {
            JsonNode parameters = object.get("parameters");
            if (parameters instanceof ArrayNode array) {
                for (int index = array.size() - 1; index >= 0; index--) {
                    var parameter = array.get(index);
                    String name = parameter.path("name").asText().toLowerCase(Locale.ROOT);
                    String mode = parameter.path("mode").asText();
                    if (privacy.parameterNames().contains(name) || mode.equalsIgnoreCase("hidden") || mode.equalsIgnoreCase("masked")) array.remove(index);
                }
            }
            JsonNode attachments = object.get("attachments");
            if (attachments instanceof ArrayNode array) {
                for (int index = array.size() - 1; index >= 0; index--)
                    if (!privacy.permits(array.get(index).path("type").asText("application/octet-stream"))) array.remove(index);
            }
            var fields = new ArrayList<String>();
            object.fieldNames().forEachRemaining(fields::add);
            for (String name : fields) {
                JsonNode value = object.get(name);
                // Protocol enums, identities and attachment references are generated structural data.
                // Scrubbing an incidental short-value match there would corrupt statuses or links.
                if (Set.of("uuid", "testCaseId", "historyId", "status", "stage", "mode", "source", "children").contains(name)) continue;
                if (value.isTextual()) object.put(name, privacy.redact(value.textValue()));
                else scrub(value, privacy);
            }
        } else if (node instanceof ArrayNode array) {
            for (int index = 0; index < array.size(); index++) {
                JsonNode value = array.get(index);
                if (value.isTextual()) array.set(index, TextNode.valueOf(privacy.redact(value.textValue())));
                else scrub(value, privacy);
            }
        }
    }
}
