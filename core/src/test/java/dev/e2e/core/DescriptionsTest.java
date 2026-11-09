package dev.e2e.core;

import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class DescriptionsTest {
    @Test void reportingDescriptionsPreserveAssociationAndFreezeMetadata() {
        Map<String,String> parameters = new HashMap<>(Map.of("browser", "chromium"));
        StepDescription step = new StepDescription("step-1", "Open account", null, parameters);
        EvidenceDescription evidence = new EvidenceDescription("Failure screen", "image/png", "png", Path.of("screen.png"), "step-1", parameters);
        parameters.clear();
        assertEquals(Map.of("browser", "chromium"), step.parameters());
        assertEquals("step-1", evidence.stepId());
        assertEquals(Map.of("browser", "chromium"), evidence.metadata());
        assertThrows(UnsupportedOperationException.class, () -> evidence.metadata().clear());
    }
}
