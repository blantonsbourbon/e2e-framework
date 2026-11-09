package dev.e2e.desktop;

import dev.e2e.core.*;
import com.fasterxml.jackson.databind.JsonNode;

final class DesktopFailures {
    private DesktopFailures() {}
    static RuntimeException translate(DesktopCommandException failure) {
        String code = failure.error().code();
        JsonNode details = failure.error().details();
        JsonNode refusal = details == null ? null : details.get("refusal");
        if (code.equals("TIMEOUT") && refusal != null && refusal.path("code").isTextual())
            code = refusal.path("code").textValue();
        if (code.equals("STALE_REF") || code.equals("SNAPSHOT_NOT_FOUND"))
            return new DesktopStaleReferenceException(failure.getMessage(), failure, code, failure.context());
        if (code.equals("AMBIGUOUS_TARGET"))
            return new LocatorAmbiguityException(failure.getMessage(), failure, code, failure.context());
        String kind = details == null ? "" : details.path("kind").asText();
        if (kind.isEmpty() && refusal != null) kind = refusal.path("details").path("kind").asText();
        if (kind.equals("locator_incomplete") || kind.equals("resolution_identity_unknown"))
            return new DesktopObservationIncompleteException(failure.getMessage(), failure, failure.context());
        return failure;
    }
}
